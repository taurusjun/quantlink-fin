#include "ctp_config.h"
#include "ctp_session.h"

#include <cassert>
#include <iostream>

int main() {
    qf::CtpConfig config = qf::CtpConfig::load("tests/fixtures/ors_server.sample.cfg");
    assert(config.frontAddrTrader == "tcp://127.0.0.1:34205");
    assert(config.frontAddrMd == "tcp://127.0.0.1:34213");
    assert(config.brokerId == "9999");
    assert(config.investorId == "000001");
    assert(config.investorIdShfe == "000001");
    assert(!config.productionMode);
    assert(config.summary().find("test-password") == std::string::npos);
    assert(config.summary().find("test-auth-code") == std::string::npos);

    qf::SimCtpSession session;
    assert(session.login());
    assert(session.state() == qf::SessionState::READY);
    assert(session.subscribe({"au2612", "ag2612", "au2612C920"}));

    qf::OrderRequest buy;
    buy.clientOrderId = 11;
    buy.instrumentId = "au2612";
    buy.side = qf::Side::BUY;
    buy.price = 918.42;
    buy.qty = 2;
    auto report = session.placeOrder(buy);
    assert(report.status == "FILLED");
    assert(report.filledQty == 2);
    assert(session.queryAccount().balance < 1'000'000);

    auto positions = session.queryPositions();
    assert(positions.size() == 1);
    assert(positions[0].instrumentId == "au2612");
    assert(positions[0].longQty == 2);

    auto cancel = session.cancelOrder(11);
    assert(cancel.status == "CANCELED");
    session.logout();
    assert(session.state() == qf::SessionState::DOWN);

    std::cout << "ctp config/sim test OK\n";
    return 0;
}
