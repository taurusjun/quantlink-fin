/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * Agent-owned strategy position
 */
@SuppressWarnings("all")
public final class StrategyPositionEncoder
{
    public static final int BLOCK_LENGTH = 200;
    public static final int TEMPLATE_ID = 26;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final StrategyPositionEncoder parentMessage = this;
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

    public StrategyPositionEncoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public StrategyPositionEncoder wrapAndApplyHeader(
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

    public static int strategyIdId()
    {
        return 1;
    }

    public static int strategyIdSinceVersion()
    {
        return 0;
    }

    public static int strategyIdEncodingOffset()
    {
        return 0;
    }

    public static int strategyIdEncodingLength()
    {
        return 64;
    }

    public static String strategyIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte strategyIdNullValue()
    {
        return (byte)0;
    }

    public static byte strategyIdMinValue()
    {
        return (byte)32;
    }

    public static byte strategyIdMaxValue()
    {
        return (byte)126;
    }

    public static int strategyIdLength()
    {
        return 64;
    }


    public StrategyPositionEncoder strategyId(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String strategyIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public StrategyPositionEncoder putStrategyId(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 0, src, srcOffset, length);

        return this;
    }

    public StrategyPositionEncoder strategyId(final String src)
    {
        final int length = 64;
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

    public StrategyPositionEncoder strategyId(final CharSequence src)
    {
        final int length = 64;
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

    public static int accountIdId()
    {
        return 2;
    }

    public static int accountIdSinceVersion()
    {
        return 0;
    }

    public static int accountIdEncodingOffset()
    {
        return 64;
    }

    public static int accountIdEncodingLength()
    {
        return 16;
    }

    public static String accountIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte accountIdNullValue()
    {
        return (byte)0;
    }

    public static byte accountIdMinValue()
    {
        return (byte)32;
    }

    public static byte accountIdMaxValue()
    {
        return (byte)126;
    }

    public static int accountIdLength()
    {
        return 16;
    }


    public StrategyPositionEncoder accountId(final int index, final byte value)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 64 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String accountIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public StrategyPositionEncoder putAccountId(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 64, src, srcOffset, length);

        return this;
    }

    public StrategyPositionEncoder accountId(final String src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 64, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 64 + start, (byte)0);
        }

        return this;
    }

    public StrategyPositionEncoder accountId(final CharSequence src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 64, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 64 + start, (byte)0);
        }

        return this;
    }

    public static int counterpartyIdId()
    {
        return 3;
    }

    public static int counterpartyIdSinceVersion()
    {
        return 0;
    }

    public static int counterpartyIdEncodingOffset()
    {
        return 80;
    }

    public static int counterpartyIdEncodingLength()
    {
        return 32;
    }

    public static String counterpartyIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte counterpartyIdNullValue()
    {
        return (byte)0;
    }

    public static byte counterpartyIdMinValue()
    {
        return (byte)32;
    }

    public static byte counterpartyIdMaxValue()
    {
        return (byte)126;
    }

    public static int counterpartyIdLength()
    {
        return 32;
    }


    public StrategyPositionEncoder counterpartyId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 80 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String counterpartyIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public StrategyPositionEncoder putCounterpartyId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 80, src, srcOffset, length);

        return this;
    }

    public StrategyPositionEncoder counterpartyId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 80, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 80 + start, (byte)0);
        }

        return this;
    }

    public StrategyPositionEncoder counterpartyId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 80, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 80 + start, (byte)0);
        }

        return this;
    }

    public static int exchangeId()
    {
        return 4;
    }

    public static int exchangeSinceVersion()
    {
        return 0;
    }

    public static int exchangeEncodingOffset()
    {
        return 112;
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


    public StrategyPositionEncoder exchange(final int index, final byte value)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 112 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String exchangeCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public StrategyPositionEncoder putExchange(final byte[] src, final int srcOffset)
    {
        final int length = 8;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 112, src, srcOffset, length);

        return this;
    }

    public StrategyPositionEncoder exchange(final String src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 112, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 112 + start, (byte)0);
        }

        return this;
    }

    public StrategyPositionEncoder exchange(final CharSequence src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 112, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 112 + start, (byte)0);
        }

        return this;
    }

    public static int instrumentIdId()
    {
        return 5;
    }

    public static int instrumentIdSinceVersion()
    {
        return 0;
    }

    public static int instrumentIdEncodingOffset()
    {
        return 120;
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


    public StrategyPositionEncoder instrumentId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 120 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String instrumentIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public StrategyPositionEncoder putInstrumentId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 120, src, srcOffset, length);

        return this;
    }

    public StrategyPositionEncoder instrumentId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 120, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 120 + start, (byte)0);
        }

        return this;
    }

    public StrategyPositionEncoder instrumentId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 120, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 120 + start, (byte)0);
        }

        return this;
    }

    public static int longQtyId()
    {
        return 6;
    }

    public static int longQtySinceVersion()
    {
        return 0;
    }

    public static int longQtyEncodingOffset()
    {
        return 152;
    }

    public static int longQtyEncodingLength()
    {
        return 4;
    }

    public static String longQtyMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int longQtyNullValue()
    {
        return -2147483648;
    }

    public static int longQtyMinValue()
    {
        return -2147483647;
    }

    public static int longQtyMaxValue()
    {
        return 2147483647;
    }

    public StrategyPositionEncoder longQty(final int value)
    {
        buffer.putInt(offset + 152, value, BYTE_ORDER);
        return this;
    }


    public static int shortQtyId()
    {
        return 7;
    }

    public static int shortQtySinceVersion()
    {
        return 0;
    }

    public static int shortQtyEncodingOffset()
    {
        return 156;
    }

    public static int shortQtyEncodingLength()
    {
        return 4;
    }

    public static String shortQtyMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int shortQtyNullValue()
    {
        return -2147483648;
    }

    public static int shortQtyMinValue()
    {
        return -2147483647;
    }

    public static int shortQtyMaxValue()
    {
        return 2147483647;
    }

    public StrategyPositionEncoder shortQty(final int value)
    {
        buffer.putInt(offset + 156, value, BYTE_ORDER);
        return this;
    }


    public static int avgPriceId()
    {
        return 8;
    }

    public static int avgPriceSinceVersion()
    {
        return 0;
    }

    public static int avgPriceEncodingOffset()
    {
        return 160;
    }

    public static int avgPriceEncodingLength()
    {
        return 8;
    }

    public static String avgPriceMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double avgPriceNullValue()
    {
        return Double.NaN;
    }

    public static double avgPriceMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double avgPriceMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public StrategyPositionEncoder avgPrice(final double value)
    {
        buffer.putDouble(offset + 160, value, BYTE_ORDER);
        return this;
    }


    public static int realizedId()
    {
        return 9;
    }

    public static int realizedSinceVersion()
    {
        return 0;
    }

    public static int realizedEncodingOffset()
    {
        return 168;
    }

    public static int realizedEncodingLength()
    {
        return 8;
    }

    public static String realizedMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double realizedNullValue()
    {
        return Double.NaN;
    }

    public static double realizedMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double realizedMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public StrategyPositionEncoder realized(final double value)
    {
        buffer.putDouble(offset + 168, value, BYTE_ORDER);
        return this;
    }


    public static int feesId()
    {
        return 10;
    }

    public static int feesSinceVersion()
    {
        return 0;
    }

    public static int feesEncodingOffset()
    {
        return 176;
    }

    public static int feesEncodingLength()
    {
        return 8;
    }

    public static String feesMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double feesNullValue()
    {
        return Double.NaN;
    }

    public static double feesMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double feesMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public StrategyPositionEncoder fees(final double value)
    {
        buffer.putDouble(offset + 176, value, BYTE_ORDER);
        return this;
    }


    public static int positionEpochId()
    {
        return 11;
    }

    public static int positionEpochSinceVersion()
    {
        return 0;
    }

    public static int positionEpochEncodingOffset()
    {
        return 184;
    }

    public static int positionEpochEncodingLength()
    {
        return 8;
    }

    public static String positionEpochMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long positionEpochNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long positionEpochMinValue()
    {
        return 0x0L;
    }

    public static long positionEpochMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public StrategyPositionEncoder positionEpoch(final long value)
    {
        buffer.putLong(offset + 184, value, BYTE_ORDER);
        return this;
    }


    public static int timestampId()
    {
        return 12;
    }

    public static int timestampSinceVersion()
    {
        return 0;
    }

    public static int timestampEncodingOffset()
    {
        return 192;
    }

    public static int timestampEncodingLength()
    {
        return 8;
    }

    public static String timestampMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long timestampNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long timestampMinValue()
    {
        return 0x0L;
    }

    public static long timestampMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public StrategyPositionEncoder timestamp(final long value)
    {
        buffer.putLong(offset + 192, value, BYTE_ORDER);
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

        final StrategyPositionDecoder decoder = new StrategyPositionDecoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
