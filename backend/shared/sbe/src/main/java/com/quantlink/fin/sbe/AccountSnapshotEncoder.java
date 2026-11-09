/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * Account funds snapshot
 */
@SuppressWarnings("all")
public final class AccountSnapshotEncoder
{
    public static final int BLOCK_LENGTH = 96;
    public static final int TEMPLATE_ID = 6;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final AccountSnapshotEncoder parentMessage = this;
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

    public AccountSnapshotEncoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public AccountSnapshotEncoder wrapAndApplyHeader(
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


    public AccountSnapshotEncoder accountId(final int index, final byte value)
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

    public AccountSnapshotEncoder putAccountId(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 0, src, srcOffset, length);

        return this;
    }

    public AccountSnapshotEncoder accountId(final String src)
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

    public AccountSnapshotEncoder accountId(final CharSequence src)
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

    public static int balanceId()
    {
        return 2;
    }

    public static int balanceSinceVersion()
    {
        return 0;
    }

    public static int balanceEncodingOffset()
    {
        return 16;
    }

    public static int balanceEncodingLength()
    {
        return 8;
    }

    public static String balanceMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double balanceNullValue()
    {
        return Double.NaN;
    }

    public static double balanceMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double balanceMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public AccountSnapshotEncoder balance(final double value)
    {
        buffer.putDouble(offset + 16, value, BYTE_ORDER);
        return this;
    }


    public static int availableId()
    {
        return 3;
    }

    public static int availableSinceVersion()
    {
        return 0;
    }

    public static int availableEncodingOffset()
    {
        return 24;
    }

    public static int availableEncodingLength()
    {
        return 8;
    }

    public static String availableMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double availableNullValue()
    {
        return Double.NaN;
    }

    public static double availableMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double availableMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public AccountSnapshotEncoder available(final double value)
    {
        buffer.putDouble(offset + 24, value, BYTE_ORDER);
        return this;
    }


    public static int marginId()
    {
        return 4;
    }

    public static int marginSinceVersion()
    {
        return 0;
    }

    public static int marginEncodingOffset()
    {
        return 32;
    }

    public static int marginEncodingLength()
    {
        return 8;
    }

    public static String marginMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double marginNullValue()
    {
        return Double.NaN;
    }

    public static double marginMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double marginMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public AccountSnapshotEncoder margin(final double value)
    {
        buffer.putDouble(offset + 32, value, BYTE_ORDER);
        return this;
    }


    public static int frozenMarginId()
    {
        return 5;
    }

    public static int frozenMarginSinceVersion()
    {
        return 0;
    }

    public static int frozenMarginEncodingOffset()
    {
        return 40;
    }

    public static int frozenMarginEncodingLength()
    {
        return 8;
    }

    public static String frozenMarginMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double frozenMarginNullValue()
    {
        return Double.NaN;
    }

    public static double frozenMarginMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double frozenMarginMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public AccountSnapshotEncoder frozenMargin(final double value)
    {
        buffer.putDouble(offset + 40, value, BYTE_ORDER);
        return this;
    }


    public static int commissionId()
    {
        return 6;
    }

    public static int commissionSinceVersion()
    {
        return 0;
    }

    public static int commissionEncodingOffset()
    {
        return 48;
    }

    public static int commissionEncodingLength()
    {
        return 8;
    }

    public static String commissionMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double commissionNullValue()
    {
        return Double.NaN;
    }

    public static double commissionMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double commissionMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public AccountSnapshotEncoder commission(final double value)
    {
        buffer.putDouble(offset + 48, value, BYTE_ORDER);
        return this;
    }


    public static int closeProfitId()
    {
        return 7;
    }

    public static int closeProfitSinceVersion()
    {
        return 0;
    }

    public static int closeProfitEncodingOffset()
    {
        return 56;
    }

    public static int closeProfitEncodingLength()
    {
        return 8;
    }

    public static String closeProfitMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double closeProfitNullValue()
    {
        return Double.NaN;
    }

    public static double closeProfitMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double closeProfitMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public AccountSnapshotEncoder closeProfit(final double value)
    {
        buffer.putDouble(offset + 56, value, BYTE_ORDER);
        return this;
    }


    public static int positionProfitId()
    {
        return 8;
    }

    public static int positionProfitSinceVersion()
    {
        return 0;
    }

    public static int positionProfitEncodingOffset()
    {
        return 64;
    }

    public static int positionProfitEncodingLength()
    {
        return 8;
    }

    public static String positionProfitMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double positionProfitNullValue()
    {
        return Double.NaN;
    }

    public static double positionProfitMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double positionProfitMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public AccountSnapshotEncoder positionProfit(final double value)
    {
        buffer.putDouble(offset + 64, value, BYTE_ORDER);
        return this;
    }


    public static int timestampId()
    {
        return 9;
    }

    public static int timestampSinceVersion()
    {
        return 0;
    }

    public static int timestampEncodingOffset()
    {
        return 72;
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

    public AccountSnapshotEncoder timestamp(final long value)
    {
        buffer.putLong(offset + 72, value, BYTE_ORDER);
        return this;
    }


    public static int depositId()
    {
        return 10;
    }

    public static int depositSinceVersion()
    {
        return 0;
    }

    public static int depositEncodingOffset()
    {
        return 80;
    }

    public static int depositEncodingLength()
    {
        return 8;
    }

    public static String depositMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double depositNullValue()
    {
        return Double.NaN;
    }

    public static double depositMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double depositMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public AccountSnapshotEncoder deposit(final double value)
    {
        buffer.putDouble(offset + 80, value, BYTE_ORDER);
        return this;
    }


    public static int withdrawId()
    {
        return 11;
    }

    public static int withdrawSinceVersion()
    {
        return 0;
    }

    public static int withdrawEncodingOffset()
    {
        return 88;
    }

    public static int withdrawEncodingLength()
    {
        return 8;
    }

    public static String withdrawMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double withdrawNullValue()
    {
        return Double.NaN;
    }

    public static double withdrawMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double withdrawMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public AccountSnapshotEncoder withdraw(final double value)
    {
        buffer.putDouble(offset + 88, value, BYTE_ORDER);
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

        final AccountSnapshotDecoder decoder = new AccountSnapshotDecoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
