/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

@SuppressWarnings("all")
public enum VenueSessionState
{
    STARTING((short)0),

    READY((short)1),

    REPLAYING((short)2),

    FENCED((short)3),

    LOST((short)4),

    /**
     * To be used to represent not present or null.
     */
    NULL_VAL((short)255);

    private final short value;

    VenueSessionState(final short value)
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
    public static VenueSessionState get(final short value)
    {
        switch (value)
        {
            case 0: return STARTING;
            case 1: return READY;
            case 2: return REPLAYING;
            case 3: return FENCED;
            case 4: return LOST;
            case 255: return NULL_VAL;
        }

        throw new IllegalArgumentException("Unknown value: " + value);
    }
}
