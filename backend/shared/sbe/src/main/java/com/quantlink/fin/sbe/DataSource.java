/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

@SuppressWarnings("all")
public enum DataSource
{
    UNKNOWN((short)0),

    CTP((short)1),

    SIM((short)2),

    REPLAY((short)3),

    ARCHIVE((short)4),

    /**
     * To be used to represent not present or null.
     */
    NULL_VAL((short)255);

    private final short value;

    DataSource(final short value)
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
    public static DataSource get(final short value)
    {
        switch (value)
        {
            case 0: return UNKNOWN;
            case 1: return CTP;
            case 2: return SIM;
            case 3: return REPLAY;
            case 4: return ARCHIVE;
            case 255: return NULL_VAL;
        }

        throw new IllegalArgumentException("Unknown value: " + value);
    }
}
