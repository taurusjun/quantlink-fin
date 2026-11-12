/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.DirectBuffer;


/**
 * Account funds snapshot
 */
@SuppressWarnings("all")
public final class AccountSnapshotDecoder
{
    public static final int BLOCK_LENGTH = 220;
    public static final int TEMPLATE_ID = 6;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final AccountSnapshotDecoder parentMessage = this;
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

    public AccountSnapshotDecoder wrap(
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

    public AccountSnapshotDecoder wrapAndApplyHeader(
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

    public AccountSnapshotDecoder sbeRewind()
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

    public double balance()
    {
        return buffer.getDouble(offset + 16, BYTE_ORDER);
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

    public double available()
    {
        return buffer.getDouble(offset + 24, BYTE_ORDER);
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

    public double margin()
    {
        return buffer.getDouble(offset + 32, BYTE_ORDER);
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

    public double frozenMargin()
    {
        return buffer.getDouble(offset + 40, BYTE_ORDER);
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

    public double commission()
    {
        return buffer.getDouble(offset + 48, BYTE_ORDER);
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

    public double closeProfit()
    {
        return buffer.getDouble(offset + 56, BYTE_ORDER);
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

    public double positionProfit()
    {
        return buffer.getDouble(offset + 64, BYTE_ORDER);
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

    public long timestamp()
    {
        return buffer.getLong(offset + 72, BYTE_ORDER);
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

    public double deposit()
    {
        return buffer.getDouble(offset + 80, BYTE_ORDER);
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

    public double withdraw()
    {
        return buffer.getDouble(offset + 88, BYTE_ORDER);
    }


    public static int counterpartyIdId()
    {
        return 30;
    }

    public static int counterpartyIdSinceVersion()
    {
        return 0;
    }

    public static int counterpartyIdEncodingOffset()
    {
        return 96;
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

        final int pos = offset + 96 + (index * 1);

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

        buffer.getBytes(offset + 96, dst, dstOffset, length);

        return length;
    }

    public String counterpartyId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 96, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getCounterpartyId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
        {
            final int c = buffer.getByte(offset + 96 + i) & 0xFF;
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


    public static int environmentId()
    {
        return 31;
    }

    public static int environmentSinceVersion()
    {
        return 0;
    }

    public static int environmentEncodingOffset()
    {
        return 128;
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

        final int pos = offset + 128 + (index * 1);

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

        buffer.getBytes(offset + 128, dst, dstOffset, length);

        return length;
    }

    public String environment()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 128, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getEnvironment(final Appendable value)
    {
        for (int i = 0; i < 16; ++i)
        {
            final int c = buffer.getByte(offset + 128 + i) & 0xFF;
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
        return 32;
    }

    public static int snapshotIdSinceVersion()
    {
        return 0;
    }

    public static int snapshotIdEncodingOffset()
    {
        return 144;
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

        final int pos = offset + 144 + (index * 1);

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

        buffer.getBytes(offset + 144, dst, dstOffset, length);

        return length;
    }

    public String snapshotId()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 144, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getSnapshotId(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 144 + i) & 0xFF;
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


    public static int tradingDayId()
    {
        return 33;
    }

    public static int tradingDaySinceVersion()
    {
        return 0;
    }

    public static int tradingDayEncodingOffset()
    {
        return 208;
    }

    public static int tradingDayEncodingLength()
    {
        return 8;
    }

    public static String tradingDayMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte tradingDayNullValue()
    {
        return (byte)0;
    }

    public static byte tradingDayMinValue()
    {
        return (byte)32;
    }

    public static byte tradingDayMaxValue()
    {
        return (byte)126;
    }

    public static int tradingDayLength()
    {
        return 8;
    }


    public byte tradingDay(final int index)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 208 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String tradingDayCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getTradingDay(final byte[] dst, final int dstOffset)
    {
        final int length = 8;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 208, dst, dstOffset, length);

        return length;
    }

    public String tradingDay()
    {
        final byte[] dst = new byte[8];
        buffer.getBytes(offset + 208, dst, 0, 8);

        int end = 0;
        for (; end < 8 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getTradingDay(final Appendable value)
    {
        for (int i = 0; i < 8; ++i)
        {
            final int c = buffer.getByte(offset + 208 + i) & 0xFF;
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


    public static int staleAfterMsId()
    {
        return 34;
    }

    public static int staleAfterMsSinceVersion()
    {
        return 0;
    }

    public static int staleAfterMsEncodingOffset()
    {
        return 216;
    }

    public static int staleAfterMsEncodingLength()
    {
        return 4;
    }

    public static String staleAfterMsMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long staleAfterMsNullValue()
    {
        return 4294967295L;
    }

    public static long staleAfterMsMinValue()
    {
        return 0L;
    }

    public static long staleAfterMsMaxValue()
    {
        return 4294967294L;
    }

    public long staleAfterMs()
    {
        return (buffer.getInt(offset + 216, BYTE_ORDER) & 0xFFFF_FFFFL);
    }


    public String toString()
    {
        if (null == buffer)
        {
            return "";
        }

        final AccountSnapshotDecoder decoder = new AccountSnapshotDecoder();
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
        builder.append("[AccountSnapshot](sbeTemplateId=");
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
        builder.append("balance=");
        builder.append(this.balance());
        builder.append('|');
        builder.append("available=");
        builder.append(this.available());
        builder.append('|');
        builder.append("margin=");
        builder.append(this.margin());
        builder.append('|');
        builder.append("frozenMargin=");
        builder.append(this.frozenMargin());
        builder.append('|');
        builder.append("commission=");
        builder.append(this.commission());
        builder.append('|');
        builder.append("closeProfit=");
        builder.append(this.closeProfit());
        builder.append('|');
        builder.append("positionProfit=");
        builder.append(this.positionProfit());
        builder.append('|');
        builder.append("timestamp=");
        builder.append(this.timestamp());
        builder.append('|');
        builder.append("deposit=");
        builder.append(this.deposit());
        builder.append('|');
        builder.append("withdraw=");
        builder.append(this.withdraw());
        builder.append('|');
        builder.append("counterpartyId=");
        for (int i = 0; i < counterpartyIdLength() && this.counterpartyId(i) > 0; i++)
        {
            builder.append((char)this.counterpartyId(i));
        }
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
        builder.append("tradingDay=");
        for (int i = 0; i < tradingDayLength() && this.tradingDay(i) > 0; i++)
        {
            builder.append((char)this.tradingDay(i));
        }
        builder.append('|');
        builder.append("staleAfterMs=");
        builder.append(this.staleAfterMs());

        limit(originalLimit);

        return builder;
    }
    
    public AccountSnapshotDecoder sbeSkip()
    {
        sbeRewind();

        return this;
    }
}
