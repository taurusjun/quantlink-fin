/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.DirectBuffer;


/**
 * Venue-scoped market data with source session and replay context
 */
@SuppressWarnings("all")
public final class MarketDataV2Decoder
{
    public static final int BLOCK_LENGTH = 305;
    public static final int TEMPLATE_ID = 29;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final MarketDataV2Decoder parentMessage = this;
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

    public MarketDataV2Decoder wrap(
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

    public MarketDataV2Decoder wrapAndApplyHeader(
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

    public MarketDataV2Decoder sbeRewind()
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


    public byte instrumentId(final int index)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);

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

        buffer.getBytes(offset + 0, dst, dstOffset, length);

        return length;
    }

    public String instrumentId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 0, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getInstrumentId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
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

        return 32;
    }


    public static int timestampId()
    {
        return 2;
    }

    public static int timestampSinceVersion()
    {
        return 0;
    }

    public static int timestampEncodingOffset()
    {
        return 32;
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
        return buffer.getLong(offset + 32, BYTE_ORDER);
    }


    public static int lastPriceId()
    {
        return 3;
    }

    public static int lastPriceSinceVersion()
    {
        return 0;
    }

    public static int lastPriceEncodingOffset()
    {
        return 40;
    }

    public static int lastPriceEncodingLength()
    {
        return 8;
    }

    public static String lastPriceMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double lastPriceNullValue()
    {
        return Double.NaN;
    }

    public static double lastPriceMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double lastPriceMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double lastPrice()
    {
        return buffer.getDouble(offset + 40, BYTE_ORDER);
    }


    public static int volumeId()
    {
        return 4;
    }

    public static int volumeSinceVersion()
    {
        return 0;
    }

    public static int volumeEncodingOffset()
    {
        return 48;
    }

    public static int volumeEncodingLength()
    {
        return 8;
    }

    public static String volumeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long volumeNullValue()
    {
        return -9223372036854775808L;
    }

    public static long volumeMinValue()
    {
        return -9223372036854775807L;
    }

    public static long volumeMaxValue()
    {
        return 9223372036854775807L;
    }

    public long volume()
    {
        return buffer.getLong(offset + 48, BYTE_ORDER);
    }


    public static int openInterestId()
    {
        return 5;
    }

    public static int openInterestSinceVersion()
    {
        return 0;
    }

    public static int openInterestEncodingOffset()
    {
        return 56;
    }

    public static int openInterestEncodingLength()
    {
        return 8;
    }

    public static String openInterestMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double openInterestNullValue()
    {
        return Double.NaN;
    }

    public static double openInterestMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double openInterestMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double openInterest()
    {
        return buffer.getDouble(offset + 56, BYTE_ORDER);
    }


    public static int syntheticId()
    {
        return 6;
    }

    public static int syntheticSinceVersion()
    {
        return 0;
    }

    public static int syntheticEncodingOffset()
    {
        return 64;
    }

    public static int syntheticEncodingLength()
    {
        return 1;
    }

    public static String syntheticMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static short syntheticNullValue()
    {
        return (short)255;
    }

    public static short syntheticMinValue()
    {
        return (short)0;
    }

    public static short syntheticMaxValue()
    {
        return (short)254;
    }

    public short synthetic()
    {
        return ((short)(buffer.getByte(offset + 64) & 0xFF));
    }


    public static int counterpartyIdId()
    {
        return 7;
    }

    public static int counterpartyIdSinceVersion()
    {
        return 0;
    }

    public static int counterpartyIdEncodingOffset()
    {
        return 65;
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

        final int pos = offset + 65 + (index * 1);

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

        buffer.getBytes(offset + 65, dst, dstOffset, length);

        return length;
    }

    public String counterpartyId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 65, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getCounterpartyId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
        {
            final int c = buffer.getByte(offset + 65 + i) & 0xFF;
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


    public static int exchangeId()
    {
        return 8;
    }

    public static int exchangeSinceVersion()
    {
        return 0;
    }

    public static int exchangeEncodingOffset()
    {
        return 97;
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

        final int pos = offset + 97 + (index * 1);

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

        buffer.getBytes(offset + 97, dst, dstOffset, length);

        return length;
    }

    public String exchange()
    {
        final byte[] dst = new byte[8];
        buffer.getBytes(offset + 97, dst, 0, 8);

        int end = 0;
        for (; end < 8 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getExchange(final Appendable value)
    {
        for (int i = 0; i < 8; ++i)
        {
            final int c = buffer.getByte(offset + 97 + i) & 0xFF;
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


    public static int sourceSessionIdId()
    {
        return 30;
    }

    public static int sourceSessionIdSinceVersion()
    {
        return 0;
    }

    public static int sourceSessionIdEncodingOffset()
    {
        return 105;
    }

    public static int sourceSessionIdEncodingLength()
    {
        return 8;
    }

    public static String sourceSessionIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long sourceSessionIdNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long sourceSessionIdMinValue()
    {
        return 0x0L;
    }

    public static long sourceSessionIdMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long sourceSessionId()
    {
        return buffer.getLong(offset + 105, BYTE_ORDER);
    }


    public static int sourcePublicationEpochId()
    {
        return 31;
    }

    public static int sourcePublicationEpochSinceVersion()
    {
        return 0;
    }

    public static int sourcePublicationEpochEncodingOffset()
    {
        return 113;
    }

    public static int sourcePublicationEpochEncodingLength()
    {
        return 8;
    }

    public static String sourcePublicationEpochMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long sourcePublicationEpochNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long sourcePublicationEpochMinValue()
    {
        return 0x0L;
    }

    public static long sourcePublicationEpochMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long sourcePublicationEpoch()
    {
        return buffer.getLong(offset + 113, BYTE_ORDER);
    }


    public static int seqId()
    {
        return 32;
    }

    public static int seqSinceVersion()
    {
        return 0;
    }

    public static int seqEncodingOffset()
    {
        return 121;
    }

    public static int seqEncodingLength()
    {
        return 8;
    }

    public static String seqMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long seqNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long seqMinValue()
    {
        return 0x0L;
    }

    public static long seqMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long seq()
    {
        return buffer.getLong(offset + 121, BYTE_ORDER);
    }


    public static int publishTimeId()
    {
        return 33;
    }

    public static int publishTimeSinceVersion()
    {
        return 0;
    }

    public static int publishTimeEncodingOffset()
    {
        return 129;
    }

    public static int publishTimeEncodingLength()
    {
        return 8;
    }

    public static String publishTimeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long publishTimeNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long publishTimeMinValue()
    {
        return 0x0L;
    }

    public static long publishTimeMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long publishTime()
    {
        return buffer.getLong(offset + 129, BYTE_ORDER);
    }


    public static int environmentId()
    {
        return 34;
    }

    public static int environmentSinceVersion()
    {
        return 0;
    }

    public static int environmentEncodingOffset()
    {
        return 137;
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

        final int pos = offset + 137 + (index * 1);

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

        buffer.getBytes(offset + 137, dst, dstOffset, length);

        return length;
    }

    public String environment()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 137, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getEnvironment(final Appendable value)
    {
        for (int i = 0; i < 16; ++i)
        {
            final int c = buffer.getByte(offset + 137 + i) & 0xFF;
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


    public static int replayEpochId()
    {
        return 35;
    }

    public static int replayEpochSinceVersion()
    {
        return 0;
    }

    public static int replayEpochEncodingOffset()
    {
        return 153;
    }

    public static int replayEpochEncodingLength()
    {
        return 8;
    }

    public static String replayEpochMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long replayEpochNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long replayEpochMinValue()
    {
        return 0x0L;
    }

    public static long replayEpochMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long replayEpoch()
    {
        return buffer.getLong(offset + 153, BYTE_ORDER);
    }


    public static int replaySessionIdId()
    {
        return 36;
    }

    public static int replaySessionIdSinceVersion()
    {
        return 0;
    }

    public static int replaySessionIdEncodingOffset()
    {
        return 161;
    }

    public static int replaySessionIdEncodingLength()
    {
        return 64;
    }

    public static String replaySessionIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte replaySessionIdNullValue()
    {
        return (byte)0;
    }

    public static byte replaySessionIdMinValue()
    {
        return (byte)32;
    }

    public static byte replaySessionIdMaxValue()
    {
        return (byte)126;
    }

    public static int replaySessionIdLength()
    {
        return 64;
    }


    public byte replaySessionId(final int index)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 161 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String replaySessionIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getReplaySessionId(final byte[] dst, final int dstOffset)
    {
        final int length = 64;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 161, dst, dstOffset, length);

        return length;
    }

    public String replaySessionId()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 161, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getReplaySessionId(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 161 + i) & 0xFF;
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


    public static int recordingIdId()
    {
        return 37;
    }

    public static int recordingIdSinceVersion()
    {
        return 0;
    }

    public static int recordingIdEncodingOffset()
    {
        return 225;
    }

    public static int recordingIdEncodingLength()
    {
        return 8;
    }

    public static String recordingIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long recordingIdNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long recordingIdMinValue()
    {
        return 0x0L;
    }

    public static long recordingIdMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long recordingId()
    {
        return buffer.getLong(offset + 225, BYTE_ORDER);
    }


    public static int framePositionId()
    {
        return 38;
    }

    public static int framePositionSinceVersion()
    {
        return 0;
    }

    public static int framePositionEncodingOffset()
    {
        return 233;
    }

    public static int framePositionEncodingLength()
    {
        return 8;
    }

    public static String framePositionMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long framePositionNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long framePositionMinValue()
    {
        return 0x0L;
    }

    public static long framePositionMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long framePosition()
    {
        return buffer.getLong(offset + 233, BYTE_ORDER);
    }


    public static int engineIdId()
    {
        return 39;
    }

    public static int engineIdSinceVersion()
    {
        return 0;
    }

    public static int engineIdEncodingOffset()
    {
        return 241;
    }

    public static int engineIdEncodingLength()
    {
        return 64;
    }

    public static String engineIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte engineIdNullValue()
    {
        return (byte)0;
    }

    public static byte engineIdMinValue()
    {
        return (byte)32;
    }

    public static byte engineIdMaxValue()
    {
        return (byte)126;
    }

    public static int engineIdLength()
    {
        return 64;
    }


    public byte engineId(final int index)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 241 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String engineIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getEngineId(final byte[] dst, final int dstOffset)
    {
        final int length = 64;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 241, dst, dstOffset, length);

        return length;
    }

    public String engineId()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 241, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getEngineId(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 241 + i) & 0xFF;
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


    private final BidsDecoder bids = new BidsDecoder(this);

    public static long bidsDecoderId()
    {
        return 10;
    }

    public static int bidsDecoderSinceVersion()
    {
        return 0;
    }

    public BidsDecoder bids()
    {
        bids.wrap(buffer);
        return bids;
    }

    public static final class BidsDecoder
        implements Iterable<BidsDecoder>, java.util.Iterator<BidsDecoder>
    {
        public static final int HEADER_SIZE = 4;
        private final MarketDataV2Decoder parentMessage;
        private DirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int blockLength;

        BidsDecoder(final MarketDataV2Decoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final DirectBuffer buffer)
        {
            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            final int limit = parentMessage.limit();
            parentMessage.limit(limit + HEADER_SIZE);
            blockLength = (buffer.getShort(limit + 0, BYTE_ORDER) & 0xFFFF);
            count = (buffer.getShort(limit + 2, BYTE_ORDER) & 0xFFFF);
        }

        public BidsDecoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + blockLength);
            ++index;

            return this;
        }

        public static int countMinValue()
        {
            return 0;
        }

        public static int countMaxValue()
        {
            return 65534;
        }

        public static int sbeHeaderSize()
        {
            return HEADER_SIZE;
        }

        public static int sbeBlockLength()
        {
            return 12;
        }

        public int actingBlockLength()
        {
            return blockLength;
        }

        public int actingVersion()
        {
            return parentMessage.actingVersion;
        }

        public int count()
        {
            return count;
        }

        public java.util.Iterator<BidsDecoder> iterator()
        {
            return this;
        }

        public void remove()
        {
            throw new UnsupportedOperationException();
        }

        public boolean hasNext()
        {
            return index < count;
        }

        public static int priceId()
        {
            return 11;
        }

        public static int priceSinceVersion()
        {
            return 0;
        }

        public static int priceEncodingOffset()
        {
            return 0;
        }

        public static int priceEncodingLength()
        {
            return 8;
        }

        public static String priceMetaAttribute(final MetaAttribute metaAttribute)
        {
            if (MetaAttribute.PRESENCE == metaAttribute)
            {
                return "required";
            }

            return "";
        }

        public static double priceNullValue()
        {
            return Double.NaN;
        }

        public static double priceMinValue()
        {
            return -1.7976931348623157E308d;
        }

        public static double priceMaxValue()
        {
            return 1.7976931348623157E308d;
        }

        public double price()
        {
            return buffer.getDouble(offset + 0, BYTE_ORDER);
        }


        public static int qtyId()
        {
            return 12;
        }

        public static int qtySinceVersion()
        {
            return 0;
        }

        public static int qtyEncodingOffset()
        {
            return 8;
        }

        public static int qtyEncodingLength()
        {
            return 4;
        }

        public static String qtyMetaAttribute(final MetaAttribute metaAttribute)
        {
            if (MetaAttribute.PRESENCE == metaAttribute)
            {
                return "required";
            }

            return "";
        }

        public static int qtyNullValue()
        {
            return -2147483648;
        }

        public static int qtyMinValue()
        {
            return -2147483647;
        }

        public static int qtyMaxValue()
        {
            return 2147483647;
        }

        public int qty()
        {
            return buffer.getInt(offset + 8, BYTE_ORDER);
        }


        public StringBuilder appendTo(final StringBuilder builder)
        {
            if (null == buffer)
            {
                return builder;
            }

            builder.append('(');
            builder.append("price=");
            builder.append(this.price());
            builder.append('|');
            builder.append("qty=");
            builder.append(this.qty());
            builder.append(')');

            return builder;
        }
        
        public BidsDecoder sbeSkip()
        {

            return this;
        }
    }

    private final AsksDecoder asks = new AsksDecoder(this);

    public static long asksDecoderId()
    {
        return 20;
    }

    public static int asksDecoderSinceVersion()
    {
        return 0;
    }

    public AsksDecoder asks()
    {
        asks.wrap(buffer);
        return asks;
    }

    public static final class AsksDecoder
        implements Iterable<AsksDecoder>, java.util.Iterator<AsksDecoder>
    {
        public static final int HEADER_SIZE = 4;
        private final MarketDataV2Decoder parentMessage;
        private DirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int blockLength;

        AsksDecoder(final MarketDataV2Decoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final DirectBuffer buffer)
        {
            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            final int limit = parentMessage.limit();
            parentMessage.limit(limit + HEADER_SIZE);
            blockLength = (buffer.getShort(limit + 0, BYTE_ORDER) & 0xFFFF);
            count = (buffer.getShort(limit + 2, BYTE_ORDER) & 0xFFFF);
        }

        public AsksDecoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + blockLength);
            ++index;

            return this;
        }

        public static int countMinValue()
        {
            return 0;
        }

        public static int countMaxValue()
        {
            return 65534;
        }

        public static int sbeHeaderSize()
        {
            return HEADER_SIZE;
        }

        public static int sbeBlockLength()
        {
            return 12;
        }

        public int actingBlockLength()
        {
            return blockLength;
        }

        public int actingVersion()
        {
            return parentMessage.actingVersion;
        }

        public int count()
        {
            return count;
        }

        public java.util.Iterator<AsksDecoder> iterator()
        {
            return this;
        }

        public void remove()
        {
            throw new UnsupportedOperationException();
        }

        public boolean hasNext()
        {
            return index < count;
        }

        public static int priceId()
        {
            return 21;
        }

        public static int priceSinceVersion()
        {
            return 0;
        }

        public static int priceEncodingOffset()
        {
            return 0;
        }

        public static int priceEncodingLength()
        {
            return 8;
        }

        public static String priceMetaAttribute(final MetaAttribute metaAttribute)
        {
            if (MetaAttribute.PRESENCE == metaAttribute)
            {
                return "required";
            }

            return "";
        }

        public static double priceNullValue()
        {
            return Double.NaN;
        }

        public static double priceMinValue()
        {
            return -1.7976931348623157E308d;
        }

        public static double priceMaxValue()
        {
            return 1.7976931348623157E308d;
        }

        public double price()
        {
            return buffer.getDouble(offset + 0, BYTE_ORDER);
        }


        public static int qtyId()
        {
            return 22;
        }

        public static int qtySinceVersion()
        {
            return 0;
        }

        public static int qtyEncodingOffset()
        {
            return 8;
        }

        public static int qtyEncodingLength()
        {
            return 4;
        }

        public static String qtyMetaAttribute(final MetaAttribute metaAttribute)
        {
            if (MetaAttribute.PRESENCE == metaAttribute)
            {
                return "required";
            }

            return "";
        }

        public static int qtyNullValue()
        {
            return -2147483648;
        }

        public static int qtyMinValue()
        {
            return -2147483647;
        }

        public static int qtyMaxValue()
        {
            return 2147483647;
        }

        public int qty()
        {
            return buffer.getInt(offset + 8, BYTE_ORDER);
        }


        public StringBuilder appendTo(final StringBuilder builder)
        {
            if (null == buffer)
            {
                return builder;
            }

            builder.append('(');
            builder.append("price=");
            builder.append(this.price());
            builder.append('|');
            builder.append("qty=");
            builder.append(this.qty());
            builder.append(')');

            return builder;
        }
        
        public AsksDecoder sbeSkip()
        {

            return this;
        }
    }

    public String toString()
    {
        if (null == buffer)
        {
            return "";
        }

        final MarketDataV2Decoder decoder = new MarketDataV2Decoder();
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
        builder.append("[MarketDataV2](sbeTemplateId=");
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
        builder.append("instrumentId=");
        for (int i = 0; i < instrumentIdLength() && this.instrumentId(i) > 0; i++)
        {
            builder.append((char)this.instrumentId(i));
        }
        builder.append('|');
        builder.append("timestamp=");
        builder.append(this.timestamp());
        builder.append('|');
        builder.append("lastPrice=");
        builder.append(this.lastPrice());
        builder.append('|');
        builder.append("volume=");
        builder.append(this.volume());
        builder.append('|');
        builder.append("openInterest=");
        builder.append(this.openInterest());
        builder.append('|');
        builder.append("synthetic=");
        builder.append(this.synthetic());
        builder.append('|');
        builder.append("counterpartyId=");
        for (int i = 0; i < counterpartyIdLength() && this.counterpartyId(i) > 0; i++)
        {
            builder.append((char)this.counterpartyId(i));
        }
        builder.append('|');
        builder.append("exchange=");
        for (int i = 0; i < exchangeLength() && this.exchange(i) > 0; i++)
        {
            builder.append((char)this.exchange(i));
        }
        builder.append('|');
        builder.append("sourceSessionId=");
        builder.append(this.sourceSessionId());
        builder.append('|');
        builder.append("sourcePublicationEpoch=");
        builder.append(this.sourcePublicationEpoch());
        builder.append('|');
        builder.append("seq=");
        builder.append(this.seq());
        builder.append('|');
        builder.append("publishTime=");
        builder.append(this.publishTime());
        builder.append('|');
        builder.append("environment=");
        for (int i = 0; i < environmentLength() && this.environment(i) > 0; i++)
        {
            builder.append((char)this.environment(i));
        }
        builder.append('|');
        builder.append("replayEpoch=");
        builder.append(this.replayEpoch());
        builder.append('|');
        builder.append("replaySessionId=");
        for (int i = 0; i < replaySessionIdLength() && this.replaySessionId(i) > 0; i++)
        {
            builder.append((char)this.replaySessionId(i));
        }
        builder.append('|');
        builder.append("recordingId=");
        builder.append(this.recordingId());
        builder.append('|');
        builder.append("framePosition=");
        builder.append(this.framePosition());
        builder.append('|');
        builder.append("engineId=");
        for (int i = 0; i < engineIdLength() && this.engineId(i) > 0; i++)
        {
            builder.append((char)this.engineId(i));
        }
        builder.append('|');
        builder.append("bids=[");
        final int bidsOriginalOffset = bids.offset;
        final int bidsOriginalIndex = bids.index;
        final BidsDecoder bids = this.bids();
        if (bids.count() > 0)
        {
            while (bids.hasNext())
            {
                bids.next().appendTo(builder);
                builder.append(',');
            }
            builder.setLength(builder.length() - 1);
        }
        bids.offset = bidsOriginalOffset;
        bids.index = bidsOriginalIndex;
        builder.append(']');
        builder.append('|');
        builder.append("asks=[");
        final int asksOriginalOffset = asks.offset;
        final int asksOriginalIndex = asks.index;
        final AsksDecoder asks = this.asks();
        if (asks.count() > 0)
        {
            while (asks.hasNext())
            {
                asks.next().appendTo(builder);
                builder.append(',');
            }
            builder.setLength(builder.length() - 1);
        }
        asks.offset = asksOriginalOffset;
        asks.index = asksOriginalIndex;
        builder.append(']');

        limit(originalLimit);

        return builder;
    }
    
    public MarketDataV2Decoder sbeSkip()
    {
        sbeRewind();
        BidsDecoder bids = this.bids();
        if (bids.count() > 0)
        {
            while (bids.hasNext())
            {
                bids.next();
                bids.sbeSkip();
            }
        }
        AsksDecoder asks = this.asks();
        if (asks.count() > 0)
        {
            while (asks.hasNext())
            {
                asks.next();
                asks.sbeSkip();
            }
        }

        return this;
    }
}
