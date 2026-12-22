/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.DirectBuffer;


/**
 * One chain's single-frame (instant C) curve, on every refit and at least every five seconds (docs/architecture/33 §4.4)
 */
@SuppressWarnings("all")
public final class InstantCurveFrameDecoder
{
    public static final int BLOCK_LENGTH = 80;
    public static final int TEMPLATE_ID = 31;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final InstantCurveFrameDecoder parentMessage = this;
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

    public InstantCurveFrameDecoder wrap(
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

    public InstantCurveFrameDecoder wrapAndApplyHeader(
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

    public InstantCurveFrameDecoder sbeRewind()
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


    public byte chainId(final int index)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String chainIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getChainId(final byte[] dst, final int dstOffset)
    {
        final int length = 32;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 0, dst, dstOffset, length);

        return length;
    }

    public String chainId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 0, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getChainId(final Appendable value)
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

    public long seq()
    {
        return buffer.getLong(offset + 32, BYTE_ORDER);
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

    public long publishedAt()
    {
        return buffer.getLong(offset + 40, BYTE_ORDER);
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

    public long fittedAt()
    {
        return buffer.getLong(offset + 48, BYTE_ORDER);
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

    public double forward()
    {
        return buffer.getDouble(offset + 56, BYTE_ORDER);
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

    public double tau()
    {
        return buffer.getDouble(offset + 64, BYTE_ORDER);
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

    public double rate()
    {
        return buffer.getDouble(offset + 72, BYTE_ORDER);
    }


    private final IvDecoder iv = new IvDecoder(this);

    public static long ivDecoderId()
    {
        return 30;
    }

    public static int ivDecoderSinceVersion()
    {
        return 0;
    }

    /**
     * vol on SurfaceCenter.KGRID; empty when the last fit gave no curve
     *
     * @return IvDecoder : vol on SurfaceCenter.KGRID; empty when the last fit gave no curve
     */
    public IvDecoder iv()
    {
        iv.wrap(buffer);
        return iv;
    }

    /**
     * vol on SurfaceCenter.KGRID; empty when the last fit gave no curve
     */

    public static final class IvDecoder
        implements Iterable<IvDecoder>, java.util.Iterator<IvDecoder>
    {
        public static final int HEADER_SIZE = 4;
        private final InstantCurveFrameDecoder parentMessage;
        private DirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int blockLength;

        IvDecoder(final InstantCurveFrameDecoder parentMessage)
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

        public IvDecoder next()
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
            return 8;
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

        public java.util.Iterator<IvDecoder> iterator()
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

        public double value()
        {
            return buffer.getDouble(offset + 0, BYTE_ORDER);
        }


        public StringBuilder appendTo(final StringBuilder builder)
        {
            if (null == buffer)
            {
                return builder;
            }

            builder.append('(');
            builder.append("value=");
            builder.append(this.value());
            builder.append(')');

            return builder;
        }
        
        public IvDecoder sbeSkip()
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

        final InstantCurveFrameDecoder decoder = new InstantCurveFrameDecoder();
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
        builder.append("[InstantCurveFrame](sbeTemplateId=");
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
        builder.append("chainId=");
        for (int i = 0; i < chainIdLength() && this.chainId(i) > 0; i++)
        {
            builder.append((char)this.chainId(i));
        }
        builder.append('|');
        builder.append("seq=");
        builder.append(this.seq());
        builder.append('|');
        builder.append("publishedAt=");
        builder.append(this.publishedAt());
        builder.append('|');
        builder.append("fittedAt=");
        builder.append(this.fittedAt());
        builder.append('|');
        builder.append("forward=");
        builder.append(this.forward());
        builder.append('|');
        builder.append("tau=");
        builder.append(this.tau());
        builder.append('|');
        builder.append("rate=");
        builder.append(this.rate());
        builder.append('|');
        builder.append("iv=[");
        final int ivOriginalOffset = iv.offset;
        final int ivOriginalIndex = iv.index;
        final IvDecoder iv = this.iv();
        if (iv.count() > 0)
        {
            while (iv.hasNext())
            {
                iv.next().appendTo(builder);
                builder.append(',');
            }
            builder.setLength(builder.length() - 1);
        }
        iv.offset = ivOriginalOffset;
        iv.index = ivOriginalIndex;
        builder.append(']');

        limit(originalLimit);

        return builder;
    }
    
    public InstantCurveFrameDecoder sbeSkip()
    {
        sbeRewind();
        IvDecoder iv = this.iv();
        if (iv.count() > 0)
        {
            while (iv.hasNext())
            {
                iv.next();
                iv.sbeSkip();
            }
        }

        return this;
    }
}
