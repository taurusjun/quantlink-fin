#include <atomic>
#include <cstdint>
#include <cstdlib>
#include <iostream>
#include <memory>
#include <string>
#include <thread>

#include "Aeron.h"
#include "concurrent/BusySpinIdleStrategy.h"

using namespace aeron;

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
    const std::int64_t subId = aeron->addSubscription("aeron:ipc", 1001);
    const std::int64_t pubId = aeron->addExclusivePublication("aeron:ipc", 1002);

    std::shared_ptr<Subscription> subscription;
    while (!(subscription = aeron->findSubscription(subId))) {
        std::this_thread::yield();
    }
    std::shared_ptr<ExclusivePublication> publication;
    while (!(publication = aeron->findExclusivePublication(pubId))) {
        std::this_thread::yield();
    }
    while (!subscription->isConnected()) {
        std::this_thread::yield();
    }

    std::shared_ptr<Image> image;
    while (!(image = subscription->imageByIndex(0))) {
        std::this_thread::yield();
    }

    BusySpinIdleStrategy idle;
    std::atomic<int> received{0};
    auto handler = [&](AtomicBuffer &buffer, index_t offset, index_t length, const Header &header) {
        (void)header;
        while (publication->offer(buffer, offset, length) < 0L) {
            idle.idle();
        }
        received.fetch_add(1, std::memory_order_relaxed);
    };

    while (received.load(std::memory_order_relaxed) < count) {
        idle.idle(image->poll(handler, 10));
    }

    std::cout << "C++ Aeron echo server received " << received.load() << std::endl;
    return 0;
}
