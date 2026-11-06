/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

@SuppressWarnings("all")
public enum OrderStatus
{
    NEW((short)1),

    ACK((short)2),

    PARTIAL((short)3),

    FILLED((short)4),

    CANCELED((short)5),

    REJECTED((short)6),

    /**
     * To be used to represent not present or null.
     */
    NULL_VAL((short)255);

    private final short value;

    OrderStatus(final short value)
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
    public static OrderStatus get(final short value)
    {
        switch (value)
        {
            case 1: return NEW;
            case 2: return ACK;
            case 3: return PARTIAL;
            case 4: return FILLED;
            case 5: return CANCELED;
            case 6: return REJECTED;
            case 255: return NULL_VAL;
        }

        throw new IllegalArgumentException("Unknown value: " + value);
    }
}
