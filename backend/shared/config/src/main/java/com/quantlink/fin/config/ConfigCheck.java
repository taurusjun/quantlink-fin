package com.quantlink.fin.config;

import java.nio.file.Path;

/** CLI for CI/deployment config validation. */
// CLI output: intentionally uses stdout/stderr, not application logging.
public final class ConfigCheck {
    private ConfigCheck() {
    }

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("usage: ConfigCheck <config.yml> [schema.json]");
            System.exit(2);
        }
        try {
            Path config = Path.of(args[0]);
            ConfigDocument document = ConfigLoader.load(config);
            if (args.length > 1) {
                ConfigLoader.validate(document, Path.of(args[1]));
            }
            System.out.println(document.toRedactedYaml());
            System.out.println("config OK profile=" + document.profile());
        } catch (ConfigException ex) {
            System.err.println("config invalid: " + ex.getMessage());
            System.exit(1);
        }
    }
}
