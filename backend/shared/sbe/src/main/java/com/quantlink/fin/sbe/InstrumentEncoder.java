/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * Futures or options instrument
 */
@SuppressWarnings("all")
public final class InstrumentEncoder
{
    public static final int BLOCK_LENGTH = 118;
    public static final int TEMPLATE_ID = 1;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final InstrumentEncoder parentMessage = this;
    private MutableDirectBuffer buffer;
    private int offset;
    private int limit;

    public int sbeBlockLength()
    {
        return BLOCK_LENGTH;
    }

    public int sbeTemplateId()
    {
        return TEMPLATE_ID;
    }

    public int sbeSchemaId()
    {
        return SCHEMA_ID;
    }

    public int sbeSchemaVersion()
    {
        return SCHEMA_VERSION;
    }

    public String sbeSemanticType()
    {
        return "";
    }

    public MutableDirectBuffer buffer()
    {
        return buffer;
    }

    public int offset()
    {
        return offset;
    }

    public InstrumentEncoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public InstrumentEncoder wrapAndApplyHeader(
        final MutableDirectBuffer buffer, final int offset, final MessageHeaderEncoder headerEncoder)
    {
        headerEncoder
            .wrap(buffer, offset)
            .blockLength(BLOCK_LENGTH)
            .templateId(TEMPLATE_ID)
            .schemaId(SCHEMA_ID)
            .version(SCHEMA_VERSION);

        return wrap(buffer, offset + MessageHeaderEncoder.ENCODED_LENGTH);
    }

    public int encodedLength()
    {
        return limit - offset;
    }

    public int limit()
    {
        return limit;
    }

    public void limit(final int limit)
    {
        this.limit = limit;
    }

    public static int instrumentIdId()
    {
        return 1;
    }

    public static int instrumentIdSinceVersion()
    {
        return 0;
    }

    public static int instrumentIdEncodingOffset()
    {
        return 0;
    }

    public static int instrumentIdEncodingLength()
    {
        return 32;
    }

    public static String instrumentIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte instrumentIdNullValue()
    {
        return (byte)0;
    }

    public static byte instrumentIdMinValue()
    {
        return (byte)32;
    }

    public static byte instrumentIdMaxValue()
    {
        return (byte)126;
    }

    public static int instrumentIdLength()
    {
        return 32;
    }


    public InstrumentEncoder instrumentId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String instrumentIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public InstrumentEncoder putInstrumentId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 0, src, srcOffset, length);

        return this;
    }

    public InstrumentEncoder instrumentId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 0, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 0 + start, (byte)0);
        }

        return this;
    }

    public InstrumentEncoder instrumentId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 0, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 0 + start, (byte)0);
        }

        return this;
    }

    public static int exchangeId()
    {
        return 2;
    }

    public static int exchangeSinceVersion()
    {
        return 0;
    }

    public static int exchangeEncodingOffset()
    {
        return 32;
    }

    public static int exchangeEncodingLength()
    {
        return 8;
    }

    public static String exchangeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte exchangeNullValue()
    {
        return (byte)0;
    }

    public static byte exchangeMinValue()
    {
        return (byte)32;
    }

    public static byte exchangeMaxValue()
    {
        return (byte)126;
    }

    public static int exchangeLength()
    {
        return 8;
    }


    public InstrumentEncoder exchange(final int index, final byte value)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 32 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String exchangeCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public InstrumentEncoder putExchange(final byte[] src, final int srcOffset)
    {
        final int length = 8;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 32, src, srcOffset, length);

        return this;
    }

    public InstrumentEncoder exchange(final String src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 32, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 32 + start, (byte)0);
        }

        return this;
    }

    public InstrumentEncoder exchange(final CharSequence src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 32, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 32 + start, (byte)0);
        }

        return this;
    }

    public static int instrumentTypeId()
    {
        return 3;
    }

    public static int instrumentTypeSinceVersion()
    {
        return 0;
    }

    public static int instrumentTypeEncodingOffset()
    {
        return 40;
    }

    public static int instrumentTypeEncodingLength()
    {
        return 1;
    }

    public static String instrumentTypeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public InstrumentEncoder instrumentType(final InstrumentType value)
    {
        buffer.putByte(offset + 40, (byte)value.value());
        return this;
    }

    public static int productId()
    {
        return 4;
    }

    public static int productSinceVersion()
    {
        return 0;
    }

    public static int productEncodingOffset()
    {
        return 41;
    }

    public static int productEncodingLength()
    {
        return 16;
    }

    public static String productMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte productNullValue()
    {
        return (byte)0;
    }

    public static byte productMinValue()
    {
        return (byte)32;
    }

    public static byte productMaxValue()
    {
        return (byte)126;
    }

    public static int productLength()
    {
        return 16;
    }


    public InstrumentEncoder product(final int index, final byte value)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 41 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String productCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public InstrumentEncoder putProduct(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 41, src, srcOffset, length);

        return this;
    }

    public InstrumentEncoder product(final String src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 41, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 41 + start, (byte)0);
        }

        return this;
    }

    public InstrumentEncoder product(final CharSequence src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 41, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 41 + start, (byte)0);
        }

        return this;
    }

    public static int underlyingIdId()
    {
        return 5;
    }

    public static int underlyingIdSinceVersion()
    {
        return 0;
    }

    public static int underlyingIdEncodingOffset()
    {
        return 57;
    }

    public static int underlyingIdEncodingLength()
    {
        return 32;
    }

    public static String underlyingIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte underlyingIdNullValue()
    {
        return (byte)0;
    }

    public static byte underlyingIdMinValue()
    {
        return (byte)32;
    }

    public static byte underlyingIdMaxValue()
    {
        return (byte)126;
    }

    public static int underlyingIdLength()
    {
        return 32;
    }


    public InstrumentEncoder underlyingId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 57 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String underlyingIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public InstrumentEncoder putUnderlyingId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 57, src, srcOffset, length);

        return this;
    }

    public InstrumentEncoder underlyingId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 57, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 57 + start, (byte)0);
        }

        return this;
    }

    public InstrumentEncoder underlyingId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 57, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 57 + start, (byte)0);
        }

        return this;
    }

    public static int expiryId()
    {
        return 6;
    }

    public static int expirySinceVersion()
    {
        return 0;
    }

    public static int expiryEncodingOffset()
    {
        return 89;
    }

    public static int expiryEncodingLength()
    {
        return 4;
    }

    public static String expiryMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long expiryNullValue()
    {
        return 4294967295L;
    }

    public static long expiryMinValue()
    {
        return 0L;
    }

    public static long expiryMaxValue()
    {
        return 4294967294L;
    }

    public InstrumentEncoder expiry(final long value)
    {
        buffer.putInt(offset + 89, (int)value, BYTE_ORDER);
        return this;
    }


    public static int strikeId()
    {
        return 7;
    }

    public static int strikeSinceVersion()
    {
        return 0;
    }

    public static int strikeEncodingOffset()
    {
        return 93;
    }

    public static int strikeEncodingLength()
    {
        return 8;
    }

    public static String strikeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double strikeNullValue()
    {
        return Double.NaN;
    }

    public static double strikeMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double strikeMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public InstrumentEncoder strike(final double value)
    {
        buffer.putDouble(offset + 93, value, BYTE_ORDER);
        return this;
    }


    public static int callPutId()
    {
        return 8;
    }

    public static int callPutSinceVersion()
    {
        return 0;
    }

    public static int callPutEncodingOffset()
    {
        return 101;
    }

    public static int callPutEncodingLength()
    {
        return 1;
    }

    public static String callPutMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public InstrumentEncoder callPut(final CallPut value)
    {
        buffer.putByte(offset + 101, value.value());
        return this;
    }

    public static int multiplierId()
    {
        return 9;
    }

    public static int multiplierSinceVersion()
    {
        return 0;
    }

    public static int multiplierEncodingOffset()
    {
        return 102;
    }

    public static int multiplierEncodingLength()
    {
        return 4;
    }

    public static String multiplierMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int multiplierNullValue()
    {
        return -2147483648;
    }

    public static int multiplierMinValue()
    {
        return -2147483647;
    }

    public static int multiplierMaxValue()
    {
        return 2147483647;
    }

    public InstrumentEncoder multiplier(final int value)
    {
        buffer.putInt(offset + 102, value, BYTE_ORDER);
        return this;
    }


    public static int tickSizeId()
    {
        return 10;
    }

    public static int tickSizeSinceVersion()
    {
        return 0;
    }

    public static int tickSizeEncodingOffset()
    {
        return 106;
    }

    public static int tickSizeEncodingLength()
    {
        return 8;
    }

    public static String tickSizeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double tickSizeNullValue()
    {
        return Double.NaN;
    }

    public static double tickSizeMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double tickSizeMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public InstrumentEncoder tickSize(final double value)
    {
        buffer.putDouble(offset + 106, value, BYTE_ORDER);
        return this;
    }


    public static int lotSizeId()
    {
        return 11;
    }

    public static int lotSizeSinceVersion()
    {
        return 0;
    }

    public static int lotSizeEncodingOffset()
    {
        return 114;
    }

    public static int lotSizeEncodingLength()
    {
        return 4;
    }

    public static String lotSizeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int lotSizeNullValue()
    {
        return -2147483648;
    }

    public static int lotSizeMinValue()
    {
        return -2147483647;
    }

    public static int lotSizeMaxValue()
    {
        return 2147483647;
    }

    public InstrumentEncoder lotSize(final int value)
    {
        buffer.putInt(offset + 114, value, BYTE_ORDER);
        return this;
    }


    public String toString()
    {
        if (null == buffer)
        {
            return "";
        }

        return appendTo(new StringBuilder()).toString();
    }

    public StringBuilder appendTo(final StringBuilder builder)
    {
        if (null == buffer)
        {
            return builder;
        }

        final InstrumentDecoder decoder = new InstrumentDecoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
