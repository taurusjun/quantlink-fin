/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * Agent-owned strategy PnL snapshot
 */
@SuppressWarnings("all")
public final class StrategyPnlEncoder
{
    public static final int BLOCK_LENGTH = 138;
    public static final int TEMPLATE_ID = 25;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final StrategyPnlEncoder parentMessage = this;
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

    public StrategyPnlEncoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public StrategyPnlEncoder wrapAndApplyHeader(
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


    public StrategyPnlEncoder strategyId(final int index, final byte value)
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

    public StrategyPnlEncoder putStrategyId(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 0, src, srcOffset, length);

        return this;
    }

    public StrategyPnlEncoder strategyId(final String src)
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

    public StrategyPnlEncoder strategyId(final CharSequence src)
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

    public StrategyPnlEncoder deploymentId(final long value)
    {
        buffer.putLong(offset + 64, value, BYTE_ORDER);
        return this;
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

    public StrategyPnlEncoder generation(final long value)
    {
        buffer.putLong(offset + 72, value, BYTE_ORDER);
        return this;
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

    public StrategyPnlEncoder positionEpoch(final long value)
    {
        buffer.putLong(offset + 80, value, BYTE_ORDER);
        return this;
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

    public StrategyPnlEncoder cashFlow(final double value)
    {
        buffer.putDouble(offset + 88, value, BYTE_ORDER);
        return this;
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

    public StrategyPnlEncoder realized(final double value)
    {
        buffer.putDouble(offset + 96, value, BYTE_ORDER);
        return this;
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

    public StrategyPnlEncoder unrealized(final double value)
    {
        buffer.putDouble(offset + 104, value, BYTE_ORDER);
        return this;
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

    public StrategyPnlEncoder fees(final double value)
    {
        buffer.putDouble(offset + 112, value, BYTE_ORDER);
        return this;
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

    public StrategyPnlEncoder pnl(final double value)
    {
        buffer.putDouble(offset + 120, value, BYTE_ORDER);
        return this;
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

    public StrategyPnlEncoder markSource(final MarkSource value)
    {
        buffer.putByte(offset + 128, (byte)value.value());
        return this;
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

    public StrategyPnlEncoder stale(final short value)
    {
        buffer.putByte(offset + 129, (byte)value);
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

    public StrategyPnlEncoder timestamp(final long value)
    {
        buffer.putLong(offset + 130, value, BYTE_ORDER);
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

        final StrategyPnlDecoder decoder = new StrategyPnlDecoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
