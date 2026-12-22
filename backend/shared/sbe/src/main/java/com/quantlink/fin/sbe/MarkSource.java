/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

@SuppressWarnings("all")
public enum MarkSource
{
    NONE((short)0),

    LAST((short)1),

    SETTLEMENT((short)2),

    SCOPED_TICK((short)3),


    /**
     * options at the instant C curve's vol, Black-76
     */
    INSTANT_CURVE((short)4),


    /**
     * some options had no curve value and are at mid
     */
    INSTANT_CURVE_AND_MID((short)5),

    /**
     * To be used to represent not present or null.
     */
    NULL_VAL((short)255);

    private final short value;

    MarkSource(final short value)
    {
        this.value = value;
    }

    /**
     * The raw encoded value in the Java type representation.
     *
     * @return the raw value encoded.
     */
    public short value()
    {
        return value;
    }

    /**
     * Lookup the enum value representing the value.
     *
     * @param value encoded to be looked up.
     * @return the enum value representing the value.
     */
    public static MarkSource get(final short value)
    {
        switch (value)
        {
            case 0: return NONE;
            case 1: return LAST;
            case 2: return SETTLEMENT;
            case 3: return SCOPED_TICK;
            case 4: return INSTANT_CURVE;
            case 5: return INSTANT_CURVE_AND_MID;
            case 255: return NULL_VAL;
        }

        throw new IllegalArgumentException("Unknown value: " + value);
    }
}
