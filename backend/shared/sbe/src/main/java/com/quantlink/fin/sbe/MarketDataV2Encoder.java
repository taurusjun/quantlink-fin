/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * Venue-scoped market data with source session and replay context
 */
@SuppressWarnings("all")
public final class MarketDataV2Encoder
{
    public static final int BLOCK_LENGTH = 305;
    public static final int TEMPLATE_ID = 29;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final MarketDataV2Encoder parentMessage = this;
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

    public MarketDataV2Encoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public MarketDataV2Encoder wrapAndApplyHeader(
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


    public MarketDataV2Encoder instrumentId(final int index, final byte value)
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

    public MarketDataV2Encoder putInstrumentId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 0, src, srcOffset, length);

        return this;
    }

    public MarketDataV2Encoder instrumentId(final String src)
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

    public MarketDataV2Encoder instrumentId(final CharSequence src)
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

    public MarketDataV2Encoder timestamp(final long value)
    {
        buffer.putLong(offset + 32, value, BYTE_ORDER);
        return this;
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

    public MarketDataV2Encoder lastPrice(final double value)
    {
        buffer.putDouble(offset + 40, value, BYTE_ORDER);
        return this;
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

    public MarketDataV2Encoder volume(final long value)
    {
        buffer.putLong(offset + 48, value, BYTE_ORDER);
        return this;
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

    public MarketDataV2Encoder openInterest(final double value)
    {
        buffer.putDouble(offset + 56, value, BYTE_ORDER);
        return this;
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

    public MarketDataV2Encoder synthetic(final short value)
    {
        buffer.putByte(offset + 64, (byte)value);
        return this;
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


    public MarketDataV2Encoder counterpartyId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 65 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String counterpartyIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public MarketDataV2Encoder putCounterpartyId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 65, src, srcOffset, length);

        return this;
    }

    public MarketDataV2Encoder counterpartyId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 65, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 65 + start, (byte)0);
        }

        return this;
    }

    public MarketDataV2Encoder counterpartyId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 65, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 65 + start, (byte)0);
        }

        return this;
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


    public MarketDataV2Encoder exchange(final int index, final byte value)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 97 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String exchangeCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public MarketDataV2Encoder putExchange(final byte[] src, final int srcOffset)
    {
        final int length = 8;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 97, src, srcOffset, length);

        return this;
    }

    public MarketDataV2Encoder exchange(final String src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 97, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 97 + start, (byte)0);
        }

        return this;
    }

    public MarketDataV2Encoder exchange(final CharSequence src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 97, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 97 + start, (byte)0);
        }

        return this;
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

    public MarketDataV2Encoder sourceSessionId(final long value)
    {
        buffer.putLong(offset + 105, value, BYTE_ORDER);
        return this;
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

    public MarketDataV2Encoder sourcePublicationEpoch(final long value)
    {
        buffer.putLong(offset + 113, value, BYTE_ORDER);
        return this;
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

    public MarketDataV2Encoder seq(final long value)
    {
        buffer.putLong(offset + 121, value, BYTE_ORDER);
        return this;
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

    public MarketDataV2Encoder publishTime(final long value)
    {
        buffer.putLong(offset + 129, value, BYTE_ORDER);
        return this;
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


    public MarketDataV2Encoder environment(final int index, final byte value)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 137 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String environmentCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public MarketDataV2Encoder putEnvironment(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 137, src, srcOffset, length);

        return this;
    }

    public MarketDataV2Encoder environment(final String src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 137, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 137 + start, (byte)0);
        }

        return this;
    }

    public MarketDataV2Encoder environment(final CharSequence src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 137, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 137 + start, (byte)0);
        }

        return this;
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

    public MarketDataV2Encoder replayEpoch(final long value)
    {
        buffer.putLong(offset + 153, value, BYTE_ORDER);
        return this;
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


    public MarketDataV2Encoder replaySessionId(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 161 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String replaySessionIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public MarketDataV2Encoder putReplaySessionId(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 161, src, srcOffset, length);

        return this;
    }

    public MarketDataV2Encoder replaySessionId(final String src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 161, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 161 + start, (byte)0);
        }

        return this;
    }

    public MarketDataV2Encoder replaySessionId(final CharSequence src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 161, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 161 + start, (byte)0);
        }

        return this;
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

    public MarketDataV2Encoder recordingId(final long value)
    {
        buffer.putLong(offset + 225, value, BYTE_ORDER);
        return this;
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

    public MarketDataV2Encoder framePosition(final long value)
    {
        buffer.putLong(offset + 233, value, BYTE_ORDER);
        return this;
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


    public MarketDataV2Encoder engineId(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 241 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String engineIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public MarketDataV2Encoder putEngineId(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 241, src, srcOffset, length);

        return this;
    }

    public MarketDataV2Encoder engineId(final String src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 241, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 241 + start, (byte)0);
        }

        return this;
    }

    public MarketDataV2Encoder engineId(final CharSequence src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 241, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 241 + start, (byte)0);
        }

        return this;
    }

    private final BidsEncoder bids = new BidsEncoder(this);

    public static long bidsId()
    {
        return 10;
    }

    public BidsEncoder bidsCount(final int count)
    {
        bids.wrap(buffer, count);
        return bids;
    }

    public static final class BidsEncoder
    {
        public static final int HEADER_SIZE = 4;
        private final MarketDataV2Encoder parentMessage;
        private MutableDirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int initialLimit;

        BidsEncoder(final MarketDataV2Encoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final MutableDirectBuffer buffer, final int count)
        {
            if (count < 0 || count > 65534)
            {
                throw new IllegalArgumentException("count outside allowed range: count=" + count);
            }

            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            this.count = count;
            final int limit = parentMessage.limit();
            initialLimit = limit;
            parentMessage.limit(limit + HEADER_SIZE);
            buffer.putShort(limit + 0, (short)12, BYTE_ORDER);
            buffer.putShort(limit + 2, (short)count, BYTE_ORDER);
        }

        public BidsEncoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + sbeBlockLength());
            ++index;

            return this;
        }

        public int resetCountToIndex()
        {
            count = index;
            buffer.putShort(initialLimit + 2, (short)count, BYTE_ORDER);

            return count;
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

        public BidsEncoder price(final double value)
        {
            buffer.putDouble(offset + 0, value, BYTE_ORDER);
            return this;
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

        public BidsEncoder qty(final int value)
        {
            buffer.putInt(offset + 8, value, BYTE_ORDER);
            return this;
        }

    }

    private final AsksEncoder asks = new AsksEncoder(this);

    public static long asksId()
    {
        return 20;
    }

    public AsksEncoder asksCount(final int count)
    {
        asks.wrap(buffer, count);
        return asks;
    }

    public static final class AsksEncoder
    {
        public static final int HEADER_SIZE = 4;
        private final MarketDataV2Encoder parentMessage;
        private MutableDirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int initialLimit;

        AsksEncoder(final MarketDataV2Encoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final MutableDirectBuffer buffer, final int count)
        {
            if (count < 0 || count > 65534)
            {
                throw new IllegalArgumentException("count outside allowed range: count=" + count);
            }

            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            this.count = count;
            final int limit = parentMessage.limit();
            initialLimit = limit;
            parentMessage.limit(limit + HEADER_SIZE);
            buffer.putShort(limit + 0, (short)12, BYTE_ORDER);
            buffer.putShort(limit + 2, (short)count, BYTE_ORDER);
        }

        public AsksEncoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + sbeBlockLength());
            ++index;

            return this;
        }

        public int resetCountToIndex()
        {
            count = index;
            buffer.putShort(initialLimit + 2, (short)count, BYTE_ORDER);

            return count;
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

        public AsksEncoder price(final double value)
        {
            buffer.putDouble(offset + 0, value, BYTE_ORDER);
            return this;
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

        public AsksEncoder qty(final int value)
        {
            buffer.putInt(offset + 8, value, BYTE_ORDER);
            return this;
        }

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

        final MarketDataV2Decoder decoder = new MarketDataV2Decoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
