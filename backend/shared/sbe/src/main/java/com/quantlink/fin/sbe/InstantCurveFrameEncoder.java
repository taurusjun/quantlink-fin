/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * One chain's single-frame (instant C) curve, on every refit and at least every five seconds (docs/architecture/33 §4.4)
 */
@SuppressWarnings("all")
public final class InstantCurveFrameEncoder
{
    public static final int BLOCK_LENGTH = 80;
    public static final int TEMPLATE_ID = 31;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final InstantCurveFrameEncoder parentMessage = this;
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

    public InstantCurveFrameEncoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public InstantCurveFrameEncoder wrapAndApplyHeader(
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

    public static int chainIdId()
    {
        return 1;
    }

    public static int chainIdSinceVersion()
    {
        return 0;
    }

    public static int chainIdEncodingOffset()
    {
        return 0;
    }

    public static int chainIdEncodingLength()
    {
        return 32;
    }

    public static String chainIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte chainIdNullValue()
    {
        return (byte)0;
    }

    public static byte chainIdMinValue()
    {
        return (byte)32;
    }

    public static byte chainIdMaxValue()
    {
        return (byte)126;
    }

    public static int chainIdLength()
    {
        return 32;
    }


    public InstantCurveFrameEncoder chainId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String chainIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public InstantCurveFrameEncoder putChainId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 0, src, srcOffset, length);

        return this;
    }

    public InstantCurveFrameEncoder chainId(final String src)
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

    public InstantCurveFrameEncoder chainId(final CharSequence src)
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

    public static int seqId()
    {
        return 2;
    }

    public static int seqSinceVersion()
    {
        return 0;
    }

    public static int seqEncodingOffset()
    {
        return 32;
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

    public InstantCurveFrameEncoder seq(final long value)
    {
        buffer.putLong(offset + 32, value, BYTE_ORDER);
        return this;
    }


    public static int publishedAtId()
    {
        return 3;
    }

    public static int publishedAtSinceVersion()
    {
        return 0;
    }

    public static int publishedAtEncodingOffset()
    {
        return 40;
    }

    public static int publishedAtEncodingLength()
    {
        return 8;
    }

    public static String publishedAtMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long publishedAtNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long publishedAtMinValue()
    {
        return 0x0L;
    }

    public static long publishedAtMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public InstantCurveFrameEncoder publishedAt(final long value)
    {
        buffer.putLong(offset + 40, value, BYTE_ORDER);
        return this;
    }


    public static int fittedAtId()
    {
        return 4;
    }

    public static int fittedAtSinceVersion()
    {
        return 0;
    }

    public static int fittedAtEncodingOffset()
    {
        return 48;
    }

    public static int fittedAtEncodingLength()
    {
        return 8;
    }

    public static String fittedAtMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long fittedAtNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long fittedAtMinValue()
    {
        return 0x0L;
    }

    public static long fittedAtMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public InstantCurveFrameEncoder fittedAt(final long value)
    {
        buffer.putLong(offset + 48, value, BYTE_ORDER);
        return this;
    }


    public static int forwardId()
    {
        return 5;
    }

    public static int forwardSinceVersion()
    {
        return 0;
    }

    public static int forwardEncodingOffset()
    {
        return 56;
    }

    public static int forwardEncodingLength()
    {
        return 8;
    }

    public static String forwardMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double forwardNullValue()
    {
        return Double.NaN;
    }

    public static double forwardMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double forwardMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public InstantCurveFrameEncoder forward(final double value)
    {
        buffer.putDouble(offset + 56, value, BYTE_ORDER);
        return this;
    }


    public static int tauId()
    {
        return 6;
    }

    public static int tauSinceVersion()
    {
        return 0;
    }

    public static int tauEncodingOffset()
    {
        return 64;
    }

    public static int tauEncodingLength()
    {
        return 8;
    }

    public static String tauMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double tauNullValue()
    {
        return Double.NaN;
    }

    public static double tauMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double tauMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public InstantCurveFrameEncoder tau(final double value)
    {
        buffer.putDouble(offset + 64, value, BYTE_ORDER);
        return this;
    }


    public static int rateId()
    {
        return 7;
    }

    public static int rateSinceVersion()
    {
        return 0;
    }

    public static int rateEncodingOffset()
    {
        return 72;
    }

    public static int rateEncodingLength()
    {
        return 8;
    }

    public static String rateMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double rateNullValue()
    {
        return Double.NaN;
    }

    public static double rateMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double rateMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public InstantCurveFrameEncoder rate(final double value)
    {
        buffer.putDouble(offset + 72, value, BYTE_ORDER);
        return this;
    }


    private final IvEncoder iv = new IvEncoder(this);

    public static long ivId()
    {
        return 30;
    }

    /**
     * vol on SurfaceCenter.KGRID; empty when the last fit gave no curve
     *
     * @param count of times the group will be encoded.
     * @return IvEncoder : encoder for the group.
     */
    public IvEncoder ivCount(final int count)
    {
        iv.wrap(buffer, count);
        return iv;
    }

    /**
     * vol on SurfaceCenter.KGRID; empty when the last fit gave no curve
     */

    public static final class IvEncoder
    {
        public static final int HEADER_SIZE = 4;
        private final InstantCurveFrameEncoder parentMessage;
        private MutableDirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int initialLimit;

        IvEncoder(final InstantCurveFrameEncoder parentMessage)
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
            buffer.putShort(limit + 0, (short)8, BYTE_ORDER);
            buffer.putShort(limit + 2, (short)count, BYTE_ORDER);
        }

        public IvEncoder next()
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
            return 8;
        }

        public static int valueId()
        {
            return 31;
        }

        public static int valueSinceVersion()
        {
            return 0;
        }

        public static int valueEncodingOffset()
        {
            return 0;
        }

        public static int valueEncodingLength()
        {
            return 8;
        }

        public static String valueMetaAttribute(final MetaAttribute metaAttribute)
        {
            if (MetaAttribute.PRESENCE == metaAttribute)
            {
                return "required";
            }

            return "";
        }

        public static double valueNullValue()
        {
            return Double.NaN;
        }

        public static double valueMinValue()
        {
            return -1.7976931348623157E308d;
        }

        public static double valueMaxValue()
        {
            return 1.7976931348623157E308d;
        }

        public IvEncoder value(final double value)
        {
            buffer.putDouble(offset + 0, value, BYTE_ORDER);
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

        final InstantCurveFrameDecoder decoder = new InstantCurveFrameDecoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
