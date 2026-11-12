/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * V2 position snapshot
 */
@SuppressWarnings("all")
public final class PositionSnapshotV2Encoder
{
    public static final int BLOCK_LENGTH = 265;
    public static final int TEMPLATE_ID = 24;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final PositionSnapshotV2Encoder parentMessage = this;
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

    public PositionSnapshotV2Encoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public PositionSnapshotV2Encoder wrapAndApplyHeader(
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

    public static int accountIdId()
    {
        return 1;
    }

    public static int accountIdSinceVersion()
    {
        return 0;
    }

    public static int accountIdEncodingOffset()
    {
        return 0;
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


    public PositionSnapshotV2Encoder accountId(final int index, final byte value)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String accountIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public PositionSnapshotV2Encoder putAccountId(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 0, src, srcOffset, length);

        return this;
    }

    public PositionSnapshotV2Encoder accountId(final String src)
    {
        final int length = 16;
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

    public PositionSnapshotV2Encoder accountId(final CharSequence src)
    {
        final int length = 16;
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

    public static int instrumentIdId()
    {
        return 2;
    }

    public static int instrumentIdSinceVersion()
    {
        return 0;
    }

    public static int instrumentIdEncodingOffset()
    {
        return 16;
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


    public PositionSnapshotV2Encoder instrumentId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 16 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String instrumentIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public PositionSnapshotV2Encoder putInstrumentId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 16, src, srcOffset, length);

        return this;
    }

    public PositionSnapshotV2Encoder instrumentId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 16, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 16 + start, (byte)0);
        }

        return this;
    }

    public PositionSnapshotV2Encoder instrumentId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 16, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 16 + start, (byte)0);
        }

        return this;
    }

    public static int longQtyId()
    {
        return 3;
    }

    public static int longQtySinceVersion()
    {
        return 0;
    }

    public static int longQtyEncodingOffset()
    {
        return 48;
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

    public PositionSnapshotV2Encoder longQty(final int value)
    {
        buffer.putInt(offset + 48, value, BYTE_ORDER);
        return this;
    }


    public static int shortQtyId()
    {
        return 4;
    }

    public static int shortQtySinceVersion()
    {
        return 0;
    }

    public static int shortQtyEncodingOffset()
    {
        return 52;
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

    public PositionSnapshotV2Encoder shortQty(final int value)
    {
        buffer.putInt(offset + 52, value, BYTE_ORDER);
        return this;
    }


    public static int todayLongId()
    {
        return 5;
    }

    public static int todayLongSinceVersion()
    {
        return 0;
    }

    public static int todayLongEncodingOffset()
    {
        return 56;
    }

    public static int todayLongEncodingLength()
    {
        return 4;
    }

    public static String todayLongMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int todayLongNullValue()
    {
        return -2147483648;
    }

    public static int todayLongMinValue()
    {
        return -2147483647;
    }

    public static int todayLongMaxValue()
    {
        return 2147483647;
    }

    public PositionSnapshotV2Encoder todayLong(final int value)
    {
        buffer.putInt(offset + 56, value, BYTE_ORDER);
        return this;
    }


    public static int todayShortId()
    {
        return 6;
    }

    public static int todayShortSinceVersion()
    {
        return 0;
    }

    public static int todayShortEncodingOffset()
    {
        return 60;
    }

    public static int todayShortEncodingLength()
    {
        return 4;
    }

    public static String todayShortMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int todayShortNullValue()
    {
        return -2147483648;
    }

    public static int todayShortMinValue()
    {
        return -2147483647;
    }

    public static int todayShortMaxValue()
    {
        return 2147483647;
    }

    public PositionSnapshotV2Encoder todayShort(final int value)
    {
        buffer.putInt(offset + 60, value, BYTE_ORDER);
        return this;
    }


    public static int yesterdayLongId()
    {
        return 7;
    }

    public static int yesterdayLongSinceVersion()
    {
        return 0;
    }

    public static int yesterdayLongEncodingOffset()
    {
        return 64;
    }

    public static int yesterdayLongEncodingLength()
    {
        return 4;
    }

    public static String yesterdayLongMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int yesterdayLongNullValue()
    {
        return -2147483648;
    }

    public static int yesterdayLongMinValue()
    {
        return -2147483647;
    }

    public static int yesterdayLongMaxValue()
    {
        return 2147483647;
    }

    public PositionSnapshotV2Encoder yesterdayLong(final int value)
    {
        buffer.putInt(offset + 64, value, BYTE_ORDER);
        return this;
    }


    public static int yesterdayShortId()
    {
        return 8;
    }

    public static int yesterdayShortSinceVersion()
    {
        return 0;
    }

    public static int yesterdayShortEncodingOffset()
    {
        return 68;
    }

    public static int yesterdayShortEncodingLength()
    {
        return 4;
    }

    public static String yesterdayShortMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int yesterdayShortNullValue()
    {
        return -2147483648;
    }

    public static int yesterdayShortMinValue()
    {
        return -2147483647;
    }

    public static int yesterdayShortMaxValue()
    {
        return 2147483647;
    }

    public PositionSnapshotV2Encoder yesterdayShort(final int value)
    {
        buffer.putInt(offset + 68, value, BYTE_ORDER);
        return this;
    }


    public static int avgPriceId()
    {
        return 9;
    }

    public static int avgPriceSinceVersion()
    {
        return 0;
    }

    public static int avgPriceEncodingOffset()
    {
        return 72;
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

    public PositionSnapshotV2Encoder avgPrice(final double value)
    {
        buffer.putDouble(offset + 72, value, BYTE_ORDER);
        return this;
    }


    public static int timestampId()
    {
        return 10;
    }

    public static int timestampSinceVersion()
    {
        return 0;
    }

    public static int timestampEncodingOffset()
    {
        return 80;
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

    public PositionSnapshotV2Encoder timestamp(final long value)
    {
        buffer.putLong(offset + 80, value, BYTE_ORDER);
        return this;
    }


    public static int longAvgPriceId()
    {
        return 11;
    }

    public static int longAvgPriceSinceVersion()
    {
        return 0;
    }

    public static int longAvgPriceEncodingOffset()
    {
        return 88;
    }

    public static int longAvgPriceEncodingLength()
    {
        return 8;
    }

    public static String longAvgPriceMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double longAvgPriceNullValue()
    {
        return Double.NaN;
    }

    public static double longAvgPriceMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double longAvgPriceMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public PositionSnapshotV2Encoder longAvgPrice(final double value)
    {
        buffer.putDouble(offset + 88, value, BYTE_ORDER);
        return this;
    }


    public static int shortAvgPriceId()
    {
        return 12;
    }

    public static int shortAvgPriceSinceVersion()
    {
        return 0;
    }

    public static int shortAvgPriceEncodingOffset()
    {
        return 96;
    }

    public static int shortAvgPriceEncodingLength()
    {
        return 8;
    }

    public static String shortAvgPriceMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double shortAvgPriceNullValue()
    {
        return Double.NaN;
    }

    public static double shortAvgPriceMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double shortAvgPriceMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public PositionSnapshotV2Encoder shortAvgPrice(final double value)
    {
        buffer.putDouble(offset + 96, value, BYTE_ORDER);
        return this;
    }


    public static int exchangeId()
    {
        return 13;
    }

    public static int exchangeSinceVersion()
    {
        return 0;
    }

    public static int exchangeEncodingOffset()
    {
        return 104;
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


    public PositionSnapshotV2Encoder exchange(final int index, final byte value)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 104 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String exchangeCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public PositionSnapshotV2Encoder putExchange(final byte[] src, final int srcOffset)
    {
        final int length = 8;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 104, src, srcOffset, length);

        return this;
    }

    public PositionSnapshotV2Encoder exchange(final String src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 104, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 104 + start, (byte)0);
        }

        return this;
    }

    public PositionSnapshotV2Encoder exchange(final CharSequence src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 104, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 104 + start, (byte)0);
        }

        return this;
    }

    public static int counterpartyIdId()
    {
        return 14;
    }

    public static int counterpartyIdSinceVersion()
    {
        return 0;
    }

    public static int counterpartyIdEncodingOffset()
    {
        return 112;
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


    public PositionSnapshotV2Encoder counterpartyId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 112 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String counterpartyIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public PositionSnapshotV2Encoder putCounterpartyId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 112, src, srcOffset, length);

        return this;
    }

    public PositionSnapshotV2Encoder counterpartyId(final String src)
    {
        final int length = 32;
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

    public PositionSnapshotV2Encoder counterpartyId(final CharSequence src)
    {
        final int length = 32;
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

    public static int deploymentIdId()
    {
        return 15;
    }

    public static int deploymentIdSinceVersion()
    {
        return 0;
    }

    public static int deploymentIdEncodingOffset()
    {
        return 144;
    }

    public static int deploymentIdEncodingLength()
    {
        return 8;
    }

    public static String deploymentIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long deploymentIdNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long deploymentIdMinValue()
    {
        return 0x0L;
    }

    public static long deploymentIdMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public PositionSnapshotV2Encoder deploymentId(final long value)
    {
        buffer.putLong(offset + 144, value, BYTE_ORDER);
        return this;
    }


    public static int deploymentGenerationId()
    {
        return 16;
    }

    public static int deploymentGenerationSinceVersion()
    {
        return 0;
    }

    public static int deploymentGenerationEncodingOffset()
    {
        return 152;
    }

    public static int deploymentGenerationEncodingLength()
    {
        return 8;
    }

    public static String deploymentGenerationMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long deploymentGenerationNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long deploymentGenerationMinValue()
    {
        return 0x0L;
    }

    public static long deploymentGenerationMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public PositionSnapshotV2Encoder deploymentGeneration(final long value)
    {
        buffer.putLong(offset + 152, value, BYTE_ORDER);
        return this;
    }


    public static int orderEpochId()
    {
        return 17;
    }

    public static int orderEpochSinceVersion()
    {
        return 0;
    }

    public static int orderEpochEncodingOffset()
    {
        return 160;
    }

    public static int orderEpochEncodingLength()
    {
        return 8;
    }

    public static String orderEpochMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long orderEpochNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long orderEpochMinValue()
    {
        return 0x0L;
    }

    public static long orderEpochMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public PositionSnapshotV2Encoder orderEpoch(final long value)
    {
        buffer.putLong(offset + 160, value, BYTE_ORDER);
        return this;
    }


    public static int fencingTokenId()
    {
        return 18;
    }

    public static int fencingTokenSinceVersion()
    {
        return 0;
    }

    public static int fencingTokenEncodingOffset()
    {
        return 168;
    }

    public static int fencingTokenEncodingLength()
    {
        return 8;
    }

    public static String fencingTokenMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long fencingTokenNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long fencingTokenMinValue()
    {
        return 0x0L;
    }

    public static long fencingTokenMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public PositionSnapshotV2Encoder fencingToken(final long value)
    {
        buffer.putLong(offset + 168, value, BYTE_ORDER);
        return this;
    }


    public static int settlementPriceId()
    {
        return 19;
    }

    public static int settlementPriceSinceVersion()
    {
        return 0;
    }

    public static int settlementPriceEncodingOffset()
    {
        return 176;
    }

    public static int settlementPriceEncodingLength()
    {
        return 8;
    }

    public static String settlementPriceMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double settlementPriceNullValue()
    {
        return Double.NaN;
    }

    public static double settlementPriceMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double settlementPriceMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public PositionSnapshotV2Encoder settlementPrice(final double value)
    {
        buffer.putDouble(offset + 176, value, BYTE_ORDER);
        return this;
    }


    public static int environmentId()
    {
        return 30;
    }

    public static int environmentSinceVersion()
    {
        return 0;
    }

    public static int environmentEncodingOffset()
    {
        return 184;
    }

    public static int environmentEncodingLength()
    {
        return 16;
    }

    public static String environmentMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte environmentNullValue()
    {
        return (byte)0;
    }

    public static byte environmentMinValue()
    {
        return (byte)32;
    }

    public static byte environmentMaxValue()
    {
        return (byte)126;
    }

    public static int environmentLength()
    {
        return 16;
    }


    public PositionSnapshotV2Encoder environment(final int index, final byte value)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 184 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String environmentCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public PositionSnapshotV2Encoder putEnvironment(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 184, src, srcOffset, length);

        return this;
    }

    public PositionSnapshotV2Encoder environment(final String src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 184, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 184 + start, (byte)0);
        }

        return this;
    }

    public PositionSnapshotV2Encoder environment(final CharSequence src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 184, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 184 + start, (byte)0);
        }

        return this;
    }

    public static int snapshotIdId()
    {
        return 31;
    }

    public static int snapshotIdSinceVersion()
    {
        return 0;
    }

    public static int snapshotIdEncodingOffset()
    {
        return 200;
    }

    public static int snapshotIdEncodingLength()
    {
        return 64;
    }

    public static String snapshotIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte snapshotIdNullValue()
    {
        return (byte)0;
    }

    public static byte snapshotIdMinValue()
    {
        return (byte)32;
    }

    public static byte snapshotIdMaxValue()
    {
        return (byte)126;
    }

    public static int snapshotIdLength()
    {
        return 64;
    }


    public PositionSnapshotV2Encoder snapshotId(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 200 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String snapshotIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public PositionSnapshotV2Encoder putSnapshotId(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 200, src, srcOffset, length);

        return this;
    }

    public PositionSnapshotV2Encoder snapshotId(final String src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 200, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 200 + start, (byte)0);
        }

        return this;
    }

    public PositionSnapshotV2Encoder snapshotId(final CharSequence src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 200, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 200 + start, (byte)0);
        }

        return this;
    }

    public static int sourceId()
    {
        return 32;
    }

    public static int sourceSinceVersion()
    {
        return 0;
    }

    public static int sourceEncodingOffset()
    {
        return 264;
    }

    public static int sourceEncodingLength()
    {
        return 1;
    }

    public static String sourceMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public PositionSnapshotV2Encoder source(final DataSource value)
    {
        buffer.putByte(offset + 264, (byte)value.value());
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

        final PositionSnapshotV2Decoder decoder = new PositionSnapshotV2Decoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
