#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <iostream>
#include <memory>
#include <string>
#include <thread>
#include <vector>

#include "Aeron.h"
#include "concurrent/BusySpinIdleStrategy.h"

using namespace aeron;

static std::int64_t percentile(std::vector<std::int64_t> &values, double p) {
    std::sort(values.begin(), values.end());
    std::size_t index = static_cast<std::size_t>(p * static_cast<double>(values.size()));
    if (index >= values.size()) index = values.size() - 1;
    return values[index];
}

int main(int argc, char **argv) {
    std::string dir;
    int count = 10000;
    for (int i = 1; i < argc; i++) {
        std::string arg = argv[i];
        if (arg == "--dir" && i + 1 < argc) {
            dir = argv[++i];
        } else if (arg == "--count" && i + 1 < argc) {
            count = std::atoi(argv[++i]);
        }
    }
    if (dir.empty()) {
        std::cerr << "usage: " << argv[0] << " --dir <aeronDir> --count N\n";
        return 2;
    }

    aeron::Context context;
    context.aeronDir(dir);
    context.preTouchMappedMemory(true);

    std::shared_ptr<Aeron> aeron = Aeron::connect(context);
    const std::int64_t pubId = aeron->addPublication("aeron:ipc", 1001);
    const std::int64_t subId = aeron->addSubscription("aeron:ipc", 1002);

    std::shared_ptr<Publication> publication;
    while (!(publication = aeron->findPublication(pubId))) {
        std::this_thread::yield();
    }
    std::shared_ptr<Subscription> subscription;
    while (!(subscription = aeron->findSubscription(subId))) {
        std::this_thread::yield();
    }
    while (!subscription->isConnected()) {
        std::this_thread::yield();
    }
    std::shared_ptr<Image> image;
    while (!(image = subscription->imageByIndex(0))) {
        std::this_thread::yield();
    }

    std::vector<std::uint8_t> payload(512, 0);
    AtomicBuffer buffer(payload.data(), payload.size());
    BusySpinIdleStrategy idle;
    std::vector<std::int64_t> latencies;
    latencies.reserve(count);

    std::atomic<int> received{0};
    auto handler = [&](AtomicBuffer &b, index_t offset, index_t length, const Header &header) {
        (void)b;
        (void)offset;
        (void)length;
        (void)header;
        received.fetch_add(1, std::memory_order_relaxed);
    };

    for (int i = 0; i < count; i++) {
        const auto start = std::chrono::steady_clock::now();
        std::int64_t position;
        while ((position = publication->offer(buffer, 0, static_cast<index_t>(payload.size()))) < 0L) {
            idle.idle();
        }
        while (received.load(std::memory_order_relaxed) <= i) {
            idle.idle(image->poll(handler, 10));
        }
        const auto elapsed = std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now() - start).count();
        latencies.push_back(elapsed);
    }

    std::cout << "C++ Aeron client: count=" << count
              << " p50=" << percentile(latencies, 0.50) << "ns"
              << " p99=" << percentile(latencies, 0.99) << "ns"
              << " p999=" << percentile(latencies, 0.999) << "ns"
              << std::endl;
    return 0;
}
