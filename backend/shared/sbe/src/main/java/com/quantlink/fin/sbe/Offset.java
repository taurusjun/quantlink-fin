/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

@SuppressWarnings("all")
public enum Offset
{
    OPEN((short)1),

    CLOSE((short)2),

    CLOSE_TODAY((short)3),

    CLOSE_YESTERDAY((short)4),

    /**
     * To be used to represent not present or null.
     */
    NULL_VAL((short)255);

    private final short value;

    Offset(final short value)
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
    public static Offset get(final short value)
    {
        switch (value)
        {
            case 1: return OPEN;
            case 2: return CLOSE;
            case 3: return CLOSE_TODAY;
            case 4: return CLOSE_YESTERDAY;
            case 255: return NULL_VAL;
        }

        throw new IllegalArgumentException("Unknown value: " + value);
    }
}
