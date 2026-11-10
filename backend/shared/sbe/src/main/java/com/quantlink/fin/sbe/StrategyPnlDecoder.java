/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.DirectBuffer;


/**
 * Agent-owned strategy PnL snapshot
 */
@SuppressWarnings("all")
public final class StrategyPnlDecoder
{
    public static final int BLOCK_LENGTH = 138;
    public static final int TEMPLATE_ID = 25;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final StrategyPnlDecoder parentMessage = this;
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

    public StrategyPnlDecoder wrap(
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

    public StrategyPnlDecoder wrapAndApplyHeader(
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

    public StrategyPnlDecoder sbeRewind()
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


    public byte strategyId(final int index)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String strategyIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getStrategyId(final byte[] dst, final int dstOffset)
    {
        final int length = 64;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 0, dst, dstOffset, length);

        return length;
    }

    public String strategyId()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 0, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getStrategyId(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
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

        return 64;
    }


    public static int deploymentIdId()
    {
        return 2;
    }

    public static int deploymentIdSinceVersion()
    {
        return 0;
    }

    public static int deploymentIdEncodingOffset()
    {
        return 64;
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
        return buffer.getLong(offset + 64, BYTE_ORDER);
    }


    public static int generationId()
    {
        return 3;
    }

    public static int generationSinceVersion()
    {
        return 0;
    }

    public static int generationEncodingOffset()
    {
        return 72;
    }

    public static int generationEncodingLength()
    {
        return 8;
    }

    public static String generationMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long generationNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long generationMinValue()
    {
        return 0x0L;
    }

    public static long generationMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long generation()
    {
        return buffer.getLong(offset + 72, BYTE_ORDER);
    }


    public static int positionEpochId()
    {
        return 4;
    }

    public static int positionEpochSinceVersion()
    {
        return 0;
    }

    public static int positionEpochEncodingOffset()
    {
        return 80;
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

    public long positionEpoch()
    {
        return buffer.getLong(offset + 80, BYTE_ORDER);
    }


    public static int cashFlowId()
    {
        return 5;
    }

    public static int cashFlowSinceVersion()
    {
        return 0;
    }

    public static int cashFlowEncodingOffset()
    {
        return 88;
    }

    public static int cashFlowEncodingLength()
    {
        return 8;
    }

    public static String cashFlowMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double cashFlowNullValue()
    {
        return Double.NaN;
    }

    public static double cashFlowMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double cashFlowMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double cashFlow()
    {
        return buffer.getDouble(offset + 88, BYTE_ORDER);
    }


    public static int realizedId()
    {
        return 6;
    }

    public static int realizedSinceVersion()
    {
        return 0;
    }

    public static int realizedEncodingOffset()
    {
        return 96;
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

    public double realized()
    {
        return buffer.getDouble(offset + 96, BYTE_ORDER);
    }


    public static int unrealizedId()
    {
        return 7;
    }

    public static int unrealizedSinceVersion()
    {
        return 0;
    }

    public static int unrealizedEncodingOffset()
    {
        return 104;
    }

    public static int unrealizedEncodingLength()
    {
        return 8;
    }

    public static String unrealizedMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double unrealizedNullValue()
    {
        return Double.NaN;
    }

    public static double unrealizedMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double unrealizedMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double unrealized()
    {
        return buffer.getDouble(offset + 104, BYTE_ORDER);
    }


    public static int feesId()
    {
        return 8;
    }

    public static int feesSinceVersion()
    {
        return 0;
    }

    public static int feesEncodingOffset()
    {
        return 112;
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

    public double fees()
    {
        return buffer.getDouble(offset + 112, BYTE_ORDER);
    }


    public static int pnlId()
    {
        return 9;
    }

    public static int pnlSinceVersion()
    {
        return 0;
    }

    public static int pnlEncodingOffset()
    {
        return 120;
    }

    public static int pnlEncodingLength()
    {
        return 8;
    }

    public static String pnlMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double pnlNullValue()
    {
        return Double.NaN;
    }

    public static double pnlMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double pnlMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double pnl()
    {
        return buffer.getDouble(offset + 120, BYTE_ORDER);
    }


    public static int markSourceId()
    {
        return 10;
    }

    public static int markSourceSinceVersion()
    {
        return 0;
    }

    public static int markSourceEncodingOffset()
    {
        return 128;
    }

    public static int markSourceEncodingLength()
    {
        return 1;
    }

    public static String markSourceMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public short markSourceRaw()
    {
        return ((short)(buffer.getByte(offset + 128) & 0xFF));
    }

    public MarkSource markSource()
    {
        return MarkSource.get(((short)(buffer.getByte(offset + 128) & 0xFF)));
    }


    public static int staleId()
    {
        return 11;
    }

    public static int staleSinceVersion()
    {
        return 0;
    }

    public static int staleEncodingOffset()
    {
        return 129;
    }

    public static int staleEncodingLength()
    {
        return 1;
    }

    public static String staleMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static short staleNullValue()
    {
        return (short)255;
    }

    public static short staleMinValue()
    {
        return (short)0;
    }

    public static short staleMaxValue()
    {
        return (short)254;
    }

    public short stale()
    {
        return ((short)(buffer.getByte(offset + 129) & 0xFF));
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
        return 130;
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
        return buffer.getLong(offset + 130, BYTE_ORDER);
    }


    public String toString()
    {
        if (null == buffer)
        {
            return "";
        }

        final StrategyPnlDecoder decoder = new StrategyPnlDecoder();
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
        builder.append("[StrategyPnl](sbeTemplateId=");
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
        builder.append("strategyId=");
        for (int i = 0; i < strategyIdLength() && this.strategyId(i) > 0; i++)
        {
            builder.append((char)this.strategyId(i));
        }
        builder.append('|');
        builder.append("deploymentId=");
        builder.append(this.deploymentId());
        builder.append('|');
        builder.append("generation=");
        builder.append(this.generation());
        builder.append('|');
        builder.append("positionEpoch=");
        builder.append(this.positionEpoch());
        builder.append('|');
        builder.append("cashFlow=");
        builder.append(this.cashFlow());
        builder.append('|');
        builder.append("realized=");
        builder.append(this.realized());
        builder.append('|');
        builder.append("unrealized=");
        builder.append(this.unrealized());
        builder.append('|');
        builder.append("fees=");
        builder.append(this.fees());
        builder.append('|');
        builder.append("pnl=");
        builder.append(this.pnl());
        builder.append('|');
        builder.append("markSource=");
        builder.append(this.markSource());
        builder.append('|');
        builder.append("stale=");
        builder.append(this.stale());
        builder.append('|');
        builder.append("timestamp=");
        builder.append(this.timestamp());

        limit(originalLimit);

        return builder;
    }
    
    public StrategyPnlDecoder sbeSkip()
    {
        sbeRewind();

        return this;
    }
}
