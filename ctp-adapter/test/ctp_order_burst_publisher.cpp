// Integration burst publisher: publishes N OrderRequestV2 messages and measures
// time until N OrderUpdateV2 messages arrive on the update stream.
#include "Aeron.h"
#include "quantlink_fin_sbe/OrderRequestV2.h"
#include "quantlink_fin_sbe/OrderUpdateV2.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cstring>
#include <iostream>
#include <memory>
#include <string>
#include <thread>
#include <vector>

using namespace std::chrono_literals;

namespace {

template <std::size_t N>
std::array<char, N> fixedField(const std::string& value) {
    std::array<char, N> out{};
    const std::size_t n = std::min(value.size(), N - 1);
    std::copy_n(value.data(), n, out.data());
    return out;
}

}  // namespace

int main(int argc, char** argv) {
    std::string dir;
    int count = 40;
    int orderStream = 2210;
    int updateStream = 2212;
    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "--dir" && i + 1 < argc) dir = argv[++i];
        else if (arg == "--count" && i + 1 < argc) count = std::atoi(argv[++i]);
        else if (arg == "--order-stream" && i + 1 < argc) orderStream = std::atoi(argv[++i]);
        else if (arg == "--update-stream" && i + 1 < argc) updateStream = std::atoi(argv[++i]);
    }
    if (dir.empty()) return 2;

    aeron::Context context;
    context.aeronDir(dir);
    context.preTouchMappedMemory(true);
    auto aeron = aeron::Aeron::connect(context);
    const auto pubId = aeron->addPublication("aeron:ipc", orderStream);
    const auto subId = aeron->addSubscription("aeron:ipc", updateStream);
    std::shared_ptr<aeron::Publication> pub;
    while (!(pub = aeron->findPublication(pubId))) std::this_thread::yield();
    std::shared_ptr<aeron::Subscription> sub;
    while (!(sub = aeron->findSubscription(subId))) std::this_thread::yield();
    for (int i = 0; i < 500 && !pub->isConnected(); ++i) std::this_thread::sleep_for(1ms);
    for (int i = 0; i < 500 && !sub->isConnected(); ++i) std::this_thread::sleep_for(1ms);

    const auto account = fixedField<16>("SIM-TEST");
    const auto counterparty = fixedField<32>("SIMTEST");
    const auto instrument = fixedField<32>("au2612");
    const auto exchange = fixedField<8>("SHFE");
    std::array<std::uint8_t, 1024> payload{};
    const auto start = std::chrono::steady_clock::now();
    for (int i = 0; i < count; ++i) {
        std::memset(payload.data(), 0, payload.size());
        aeron::AtomicBuffer buffer(payload.data(), payload.size());
        quantlink_fin_sbe::OrderRequestV2 request;
        const auto requestId = fixedField<64>("req-" + std::to_string(i));
        const auto strategy = fixedField<64>("STRAT-BURST");
        const auto route = fixedField<32>("route-burst");
        const auto environment = fixedField<8>("SHADOW");
        request.wrapAndApplyHeader(reinterpret_cast<char*>(payload.data()), 0, payload.size())
            .clientOrderId(static_cast<std::uint64_t>(i + 1))
            .putInstrumentId(instrument.data())
            .side(quantlink_fin_sbe::Side::BUY)
            .offsetFlag(quantlink_fin_sbe::Offset::OPEN)
            .orderType(quantlink_fin_sbe::OrderType::LIMIT)
            .timeInForce(quantlink_fin_sbe::TimeInForce::DAY)
            .price(918.40)
            .qty(1)
            .putAccountId(account.data())
            .putTargetAgentId("")
            .putCounterpartyId(counterparty.data())
            .putExchange(exchange.data())
            .putRequestId(requestId.data())
            .putStrategyKey(strategy.data())
            .putRouteId(route.data())
            .putEnvironment(environment.data());
        std::int64_t result = -1;
        while ((result = pub->offer(buffer, 0, request.encodedLength() + 8)) < 0) {
            std::this_thread::yield();
        }
    }
    int updates = 0;
    std::chrono::steady_clock::duration at20{};
    std::chrono::steady_clock::duration at40{};
    auto onUpdate = [&](aeron::AtomicBuffer&, aeron::index_t, aeron::index_t, const aeron::Header&) {
        ++updates;
        const auto elapsed = std::chrono::steady_clock::now() - start;
        if (updates == 20) at20 = elapsed;
        if (updates == count) at40 = elapsed;
    };
    const auto deadline = std::chrono::steady_clock::now() + 3s;
    while (updates < count && std::chrono::steady_clock::now() < deadline) {
        if (sub->poll(onUpdate, 10) == 0) std::this_thread::sleep_for(100us);
    }
    std::cout << "published=" << count << " updates=" << updates << " elapsed_ms="
              << std::chrono::duration<double, std::milli>(
                     std::chrono::steady_clock::now() - start).count();
    if (updates >= 20) {
        std::cout << " first20_ms="
                  << std::chrono::duration<double, std::milli>(at20).count();
    }
    if (updates >= count) {
        std::cout << " all_ms="
                  << std::chrono::duration<double, std::milli>(at40).count();
    }
    std::cout << "\n";
    return updates == count ? 0 : 1;
}
