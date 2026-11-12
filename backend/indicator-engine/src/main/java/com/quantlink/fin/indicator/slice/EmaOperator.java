package com.quantlink.fin.indicator.slice;

/** Operator seam: state creation is explicit, not hidden in a route table. */
public final class EmaOperator {
    public EmaState create(IndicatorSpec spec) {
        return new EmaState(spec.period());
    }
}
