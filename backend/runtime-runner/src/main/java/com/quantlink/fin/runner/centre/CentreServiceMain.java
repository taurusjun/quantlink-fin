package com.quantlink.fin.runner.centre;

import com.quantlink.logging.LoggingContext;
import com.quantlink.fin.aeron.AeronMediaDriverMain;
import com.quantlink.fin.runner.panel.OptionPanelMain;

/**
 * The centre service (docs/architecture/33 §4): the only process that computes
 * the quote centre of each chain.
 *
 * <p>It is the option panel's program in its centre role: it reads the same
 * chains from the same quote source and runs the same centre code, keeps each
 * chain's state in {@code QF_PANEL_CENTER_DIR} with a copy in the control plane,
 * and publishes a {@link CentreFrame} per chain every minute on Aeron stream
 * {@link com.quantlink.fin.aeron.AeronStreams#CENTRE_FRAME}. The display panel
 * and the vol_reversion strategy read those frames; neither computes a centre.
 * It publishes no panel snapshots.</p>
 *
 * <p>Environment: as the option panel ({@code deploy/panel.env.example}), plus
 * {@code QF_CENTRE_AERON_DIR}, the media driver directory its frames go through
 * (the readers set the same value), and {@code QF_CENTRE_EMBEDDED_DRIVER=true} on
 * a host with no media driver of its own.</p>
 */
public final class CentreServiceMain {
    private CentreServiceMain() {
    }

    public static void main(String[] args) throws Exception {
        LoggingContext.install("centre-service");
        String dir = System.getenv().getOrDefault("QF_CENTRE_AERON_DIR", "");
        // a host without a media driver of its own (pc117) runs one inside this process;
        // the display panel reads through it, so the centre service starts first
        AutoCloseable driver = Boolean.parseBoolean(System.getenv().getOrDefault("QF_CENTRE_EMBEDDED_DRIVER", "false"))
            ? AeronMediaDriverMain.embedded(dir) : null;
        try {
            OptionPanelMain.start(OptionPanelMain.Role.CENTRE);
        } finally {
            if (driver != null) driver.close();
        }
    }
}
