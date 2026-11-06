package com.quantlink.fin.aeron;

public final class AeronStreams {
    public static final String CHANNEL = "aeron:ipc";
    public static final int MARKET_DATA = 1001;
    public static final int ORDER_REQUEST = 2001;
    public static final int ORDER_UPDATE = 2002;
    public static final int TRADE = 2003;
    public static final int CANCEL_REQUEST = 2004;
    public static final int GATEWAY_HEALTH = 2005;

    private AeronStreams() {
    }
}
