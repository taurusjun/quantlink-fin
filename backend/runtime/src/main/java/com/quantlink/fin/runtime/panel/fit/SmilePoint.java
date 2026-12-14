package com.quantlink.fin.runtime.panel.fit;

/**
 * One point handed to the smile fit: either a merged two-sided quote or a
 * one-sided constraint.
 *
 * <p>The research code keeps these in a mutable dataclass because
 * {@code classify} assigns the regression weight and the A/B class in place.
 * The same split is kept here: {@link SmilePoints} builds and classifies, the
 * fitter only reads.</p>
 */
public final class SmilePoint {
    public enum Kind { BOTH, SINGLE }

    private final double strike;
    private final double x;
    private final double iv;
    private final double spreadIv;
    private final Kind kind;
    private final boolean call;
    private final double lower;
    private final double upper;
    private double weight = 1.0;
    private char cls;

    private SmilePoint(double strike, double x, double iv, double spreadIv, Kind kind,
                       boolean call, double lower, double upper) {
        this.strike = strike;
        this.x = x;
        this.iv = iv;
        this.spreadIv = spreadIv;
        this.kind = kind;
        this.call = call;
        this.lower = lower;
        this.upper = upper;
    }

    /** A merged quote carrying a mid vol and an IV spread. */
    public static SmilePoint both(double strike, double x, double iv, double spreadIv, boolean call) {
        return new SmilePoint(strike, x, iv, spreadIv, Kind.BOTH, call, Double.NaN, Double.NaN);
    }

    /** A one-sided quote: only the bid (lower) or the ask (upper) survived. */
    public static SmilePoint single(double strike, double x, double lower, double upper, boolean call) {
        return new SmilePoint(strike, x, Double.NaN, Double.NaN, Kind.SINGLE, call, lower, upper);
    }

    public double strike() {
        return strike;
    }

    /** Log-moneyness normalised by the square root of the horizon, {@code ln(K/F)/sqrt(tau)}. */
    public double x() {
        return x;
    }

    public double iv() {
        return iv;
    }

    public double spreadIv() {
        return spreadIv;
    }

    public Kind kind() {
        return kind;
    }

    public boolean call() {
        return call;
    }

    public double lower() {
        return lower;
    }

    public double upper() {
        return upper;
    }

    public double weight() {
        return weight;
    }

    public char cls() {
        return cls;
    }

    void weight(double value) {
        this.weight = value;
    }

    void cls(char value) {
        this.cls = value;
    }
}
