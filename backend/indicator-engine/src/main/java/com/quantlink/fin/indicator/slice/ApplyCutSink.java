package com.quantlink.fin.indicator.slice;

import java.io.IOException;

/** Durable applyCut sink (text POC or segmented AQJ journal). */
public interface ApplyCutSink {
    void write(ApplyCut cut) throws IOException;
}
