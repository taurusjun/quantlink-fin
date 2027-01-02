package com.quantlink.fin.aeron;

public final class AeronStreams {
    public static final String CHANNEL = "aeron:ipc";
    public static final int MARKET_DATA = 1001;
    /** One {@code CentreFrame} per chain per minute from the centre service (docs/architecture/33 §4). */
    public static final int CENTRE_FRAME = 1101;
    public static final int ORDER_REQUEST = 2001;
    public static final int ORDER_UPDATE = 2002;
    public static final int TRADE = 2003;
    public static final int CANCEL_REQUEST = 2004;
    public static final int GATEWAY_HEALTH = 2005;
    public static final int POSITION_SNAPSHOT = 2006;
    public static final int SIMVENUE_POSITION_SNAPSHOT = 2014;
    public static final int GUOSHENG_POSITION_SNAPSHOT = 2013;
    public static final int GUOSHENG_ACCOUNT_SNAPSHOT = 2015;
    public static final int GUOSHENG_ORDER_SNAPSHOT = 2016;
    public static final int GUOSHENG_TRADE_SNAPSHOT = 2017;
    public static final int SIMVENUE_ACCOUNT_SNAPSHOT = 2018;
    public static final int ACCOUNT_SNAPSHOT = 2007;
    public static final int CTP_ORDER_SNAPSHOT = 2008;
    public static final int CTP_TRADE_SNAPSHOT = 2009;
    public static final int SIMNOW7X24_POSITION_SNAPSHOT = 2019;
    public static final int SIMNOW7X24_ACCOUNT_SNAPSHOT = 2020;
    public static final int SIMNOW7X24_ORDER_SNAPSHOT = 2021;
    public static final int SIMNOW7X24_TRADE_SNAPSHOT = 2022;
    public static final int STRATEGY_PNL = 2010;
    public static final int STRATEGY_POSITION = 2011;
    public static final int INDICATOR = 2012;

    /**
     * Stream allocation plan:
     *   1000-1099  market data
     *   2001-2005  legacy execution streams (Phase 0 compatibility)
     *   2100-2999  Sim/Test execution slots (10 streams per slot)
     *   3000-3999  Prod execution slots (10 streams per slot)
     *   4000-4999  telemetry / control / reconciliation
     *
     * A slot uses: order, cancel, update, trade, health, then 5 reserved IDs.
     */
    public static final int TEST_EXECUTION_STREAM_BASE = 2100;
    public static final int PROD_EXECUTION_STREAM_BASE = 3000;
    public static final int TELEMETRY_STREAM_BASE = 4000;
    public static final int STREAMS_PER_SLOT = 10;

    private AeronStreams() {
    }
}
