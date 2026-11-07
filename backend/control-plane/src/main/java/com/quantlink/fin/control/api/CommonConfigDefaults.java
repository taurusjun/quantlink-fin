package com.quantlink.fin.control.api;

import java.util.LinkedHashMap;
import java.util.Map;

/** Default common execution/risk config used before a strategy has an explicit row. */
final class CommonConfigDefaults {
    private CommonConfigDefaults() {
    }

    static Map<String, Object> of(String strategyId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("strategy_id", strategyId);
        out.put("size", 1);
        out.put("max_size", 16);
        out.put("bid_size", 4);
        out.put("ask_size", 4);
        out.put("bid_max_size", 32);
        out.put("ask_max_size", 32);
        out.put("max_quote_level", 3);
        out.put("supporting_orders", 2);
        out.put("max_orders", 2);
        out.put("max_traded_qty", 0);
        out.put("cross_value", 3.0);
        out.put("slop_ticks", 0.5);
        out.put("max_open_orders", 2);
        out.put("max_loss", 0.0);
        out.put("upnl_loss", 0.0);
        out.put("stop_loss", 0.0);
        out.put("closeout_before_end_minutes", 3);
        out.put("aggressive_before_end_minutes", 1);
        out.put("advanced_json", "{}");
        out.put("updated_at", null);
        return out;
    }
}
