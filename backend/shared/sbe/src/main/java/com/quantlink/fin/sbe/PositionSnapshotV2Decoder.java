/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.DirectBuffer;


/**
 * V2 position snapshot
 */
@SuppressWarnings("all")
public final class PositionSnapshotV2Decoder
{
    public static final int BLOCK_LENGTH = 265;
    public static final int TEMPLATE_ID = 24;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final PositionSnapshotV2Decoder parentMessage = this;
    private DirectBuffer buffer;
    private int offset;
    private int limit;
    int actingBlockLength;
    int actingVersion;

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

    public DirectBuffer buffer()
    {
        return buffer;
    }

    public int offset()
    {
        return offset;
    }

    public PositionSnapshotV2Decoder wrap(
        final DirectBuffer buffer,
        final int offset,
        final int actingBlockLength,
        final int actingVersion)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        this.actingBlockLength = actingBlockLength;
        this.actingVersion = actingVersion;
        limit(offset + actingBlockLength);

        return this;
    }

    public PositionSnapshotV2Decoder wrapAndApplyHeader(
        final DirectBuffer buffer,
        final int offset,
        final MessageHeaderDecoder headerDecoder)
    {
        headerDecoder.wrap(buffer, offset);

        final int templateId = headerDecoder.templateId();
        if (TEMPLATE_ID != templateId)
        {
            throw new IllegalStateException("Invalid TEMPLATE_ID: " + templateId);
        }

        return wrap(
            buffer,
            offset + MessageHeaderDecoder.ENCODED_LENGTH,
            headerDecoder.blockLength(),
            headerDecoder.version());
    }

    public PositionSnapshotV2Decoder sbeRewind()
    {
        return wrap(buffer, offset, actingBlockLength, actingVersion);
    }

    public int sbeDecodedLength()
    {
        final int currentLimit = limit();
        sbeSkip();
        final int decodedLength = encodedLength();
        limit(currentLimit);

        return decodedLength;
    }

    public int actingVersion()
    {
        return actingVersion;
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


    public byte accountId(final int index)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String accountIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getAccountId(final byte[] dst, final int dstOffset)
    {
        final int length = 16;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 0, dst, dstOffset, length);

        return length;
    }

    public String accountId()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 0, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getAccountId(final Appendable value)
    {
        for (int i = 0; i < 16; ++i)
        {
            final int c = buffer.getByte(offset + 0 + i) & 0xFF;
            if (c == 0)
            {
                return i;
            }

            try
            {
                value.append(c > 127 ? '?' : (char)c);
            }
            catch (final java.io.IOException ex)
            {
                throw new java.io.UncheckedIOException(ex);
            }
        }

        return 16;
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


    public byte instrumentId(final int index)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 16 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String instrumentIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getInstrumentId(final byte[] dst, final int dstOffset)
    {
        final int length = 32;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 16, dst, dstOffset, length);

        return length;
    }

    public String instrumentId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 16, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getInstrumentId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
        {
            final int c = buffer.getByte(offset + 16 + i) & 0xFF;
            if (c == 0)
            {
                return i;
            }

            try
            {
                value.append(c > 127 ? '?' : (char)c);
            }
            catch (final java.io.IOException ex)
            {
                throw new java.io.UncheckedIOException(ex);
            }
        }

        return 32;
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

    public int longQty()
    {
        return buffer.getInt(offset + 48, BYTE_ORDER);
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

    public int shortQty()
    {
        return buffer.getInt(offset + 52, BYTE_ORDER);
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

    public int todayLong()
    {
        return buffer.getInt(offset + 56, BYTE_ORDER);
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

    public int todayShort()
    {
        return buffer.getInt(offset + 60, BYTE_ORDER);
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

    public int yesterdayLong()
    {
        return buffer.getInt(offset + 64, BYTE_ORDER);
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

    public int yesterdayShort()
    {
        return buffer.getInt(offset + 68, BYTE_ORDER);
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

    public double avgPrice()
    {
        return buffer.getDouble(offset + 72, BYTE_ORDER);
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

    public long timestamp()
    {
        return buffer.getLong(offset + 80, BYTE_ORDER);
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

    public double longAvgPrice()
    {
        return buffer.getDouble(offset + 88, BYTE_ORDER);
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

    public double shortAvgPrice()
    {
        return buffer.getDouble(offset + 96, BYTE_ORDER);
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


    public byte exchange(final int index)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 104 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String exchangeCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getExchange(final byte[] dst, final int dstOffset)
    {
        final int length = 8;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 104, dst, dstOffset, length);

        return length;
    }

    public String exchange()
    {
        final byte[] dst = new byte[8];
        buffer.getBytes(offset + 104, dst, 0, 8);

        int end = 0;
        for (; end < 8 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getExchange(final Appendable value)
    {
        for (int i = 0; i < 8; ++i)
        {
            final int c = buffer.getByte(offset + 104 + i) & 0xFF;
            if (c == 0)
            {
                return i;
            }

            try
            {
                value.append(c > 127 ? '?' : (char)c);
            }
            catch (final java.io.IOException ex)
            {
                throw new java.io.UncheckedIOException(ex);
            }
        }

        return 8;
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


    public byte counterpartyId(final int index)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 112 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String counterpartyIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getCounterpartyId(final byte[] dst, final int dstOffset)
    {
        final int length = 32;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 112, dst, dstOffset, length);

        return length;
    }

    public String counterpartyId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 112, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getCounterpartyId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
        {
            final int c = buffer.getByte(offset + 112 + i) & 0xFF;
            if (c == 0)
            {
                return i;
            }

            try
            {
                value.append(c > 127 ? '?' : (char)c);
            }
            catch (final java.io.IOException ex)
            {
                throw new java.io.UncheckedIOException(ex);
            }
        }

        return 32;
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

    public long deploymentId()
    {
        return buffer.getLong(offset + 144, BYTE_ORDER);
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

    public long deploymentGeneration()
    {
        return buffer.getLong(offset + 152, BYTE_ORDER);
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

    public long orderEpoch()
    {
        return buffer.getLong(offset + 160, BYTE_ORDER);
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

    public long fencingToken()
    {
        return buffer.getLong(offset + 168, BYTE_ORDER);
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

    public double settlementPrice()
    {
        return buffer.getDouble(offset + 176, BYTE_ORDER);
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


    public byte environment(final int index)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 184 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String environmentCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getEnvironment(final byte[] dst, final int dstOffset)
    {
        final int length = 16;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 184, dst, dstOffset, length);

        return length;
    }

    public String environment()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 184, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getEnvironment(final Appendable value)
    {
        for (int i = 0; i < 16; ++i)
        {
            final int c = buffer.getByte(offset + 184 + i) & 0xFF;
            if (c == 0)
            {
                return i;
            }

            try
            {
                value.append(c > 127 ? '?' : (char)c);
            }
            catch (final java.io.IOException ex)
            {
                throw new java.io.UncheckedIOException(ex);
            }
        }

        return 16;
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


    public byte snapshotId(final int index)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 200 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String snapshotIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getSnapshotId(final byte[] dst, final int dstOffset)
    {
        final int length = 64;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 200, dst, dstOffset, length);

        return length;
    }

    public String snapshotId()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 200, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getSnapshotId(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 200 + i) & 0xFF;
            if (c == 0)
            {
                return i;
            }

            try
            {
                value.append(c > 127 ? '?' : (char)c);
            }
            catch (final java.io.IOException ex)
            {
                throw new java.io.UncheckedIOException(ex);
            }
        }

        return 64;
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

    public short sourceRaw()
    {
        return ((short)(buffer.getByte(offset + 264) & 0xFF));
    }

    public DataSource source()
    {
        return DataSource.get(((short)(buffer.getByte(offset + 264) & 0xFF)));
    }


    public String toString()
    {
        if (null == buffer)
        {
            return "";
        }

        final PositionSnapshotV2Decoder decoder = new PositionSnapshotV2Decoder();
        decoder.wrap(buffer, offset, actingBlockLength, actingVersion);

        return decoder.appendTo(new StringBuilder()).toString();
    }

    public StringBuilder appendTo(final StringBuilder builder)
    {
        if (null == buffer)
        {
            return builder;
        }

        final int originalLimit = limit();
        limit(offset + actingBlockLength);
        builder.append("[PositionSnapshotV2](sbeTemplateId=");
        builder.append(TEMPLATE_ID);
        builder.append("|sbeSchemaId=");
        builder.append(SCHEMA_ID);
        builder.append("|sbeSchemaVersion=");
        if (parentMessage.actingVersion != SCHEMA_VERSION)
        {
            builder.append(parentMessage.actingVersion);
            builder.append('/');
        }
        builder.append(SCHEMA_VERSION);
        builder.append("|sbeBlockLength=");
        if (actingBlockLength != BLOCK_LENGTH)
        {
            builder.append(actingBlockLength);
            builder.append('/');
        }
        builder.append(BLOCK_LENGTH);
        builder.append("):");
        builder.append("accountId=");
        for (int i = 0; i < accountIdLength() && this.accountId(i) > 0; i++)
        {
            builder.append((char)this.accountId(i));
        }
        builder.append('|');
        builder.append("instrumentId=");
        for (int i = 0; i < instrumentIdLength() && this.instrumentId(i) > 0; i++)
        {
            builder.append((char)this.instrumentId(i));
        }
        builder.append('|');
        builder.append("longQty=");
        builder.append(this.longQty());
        builder.append('|');
        builder.append("shortQty=");
        builder.append(this.shortQty());
        builder.append('|');
        builder.append("todayLong=");
        builder.append(this.todayLong());
        builder.append('|');
        builder.append("todayShort=");
        builder.append(this.todayShort());
        builder.append('|');
        builder.append("yesterdayLong=");
        builder.append(this.yesterdayLong());
        builder.append('|');
        builder.append("yesterdayShort=");
        builder.append(this.yesterdayShort());
        builder.append('|');
        builder.append("avgPrice=");
        builder.append(this.avgPrice());
        builder.append('|');
        builder.append("timestamp=");
        builder.append(this.timestamp());
        builder.append('|');
        builder.append("longAvgPrice=");
        builder.append(this.longAvgPrice());
        builder.append('|');
        builder.append("shortAvgPrice=");
        builder.append(this.shortAvgPrice());
        builder.append('|');
        builder.append("exchange=");
        for (int i = 0; i < exchangeLength() && this.exchange(i) > 0; i++)
        {
            builder.append((char)this.exchange(i));
        }
        builder.append('|');
        builder.append("counterpartyId=");
        for (int i = 0; i < counterpartyIdLength() && this.counterpartyId(i) > 0; i++)
        {
            builder.append((char)this.counterpartyId(i));
        }
        builder.append('|');
        builder.append("deploymentId=");
        builder.append(this.deploymentId());
        builder.append('|');
        builder.append("deploymentGeneration=");
        builder.append(this.deploymentGeneration());
        builder.append('|');
        builder.append("orderEpoch=");
        builder.append(this.orderEpoch());
        builder.append('|');
        builder.append("fencingToken=");
        builder.append(this.fencingToken());
        builder.append('|');
        builder.append("settlementPrice=");
        builder.append(this.settlementPrice());
        builder.append('|');
        builder.append("environment=");
        for (int i = 0; i < environmentLength() && this.environment(i) > 0; i++)
        {
            builder.append((char)this.environment(i));
        }
        builder.append('|');
        builder.append("snapshotId=");
        for (int i = 0; i < snapshotIdLength() && this.snapshotId(i) > 0; i++)
        {
            builder.append((char)this.snapshotId(i));
        }
        builder.append('|');
        builder.append("source=");
        builder.append(this.source());

        limit(originalLimit);

        return builder;
    }
    
    public PositionSnapshotV2Decoder sbeSkip()
    {
        sbeRewind();

        return this;
    }
}
