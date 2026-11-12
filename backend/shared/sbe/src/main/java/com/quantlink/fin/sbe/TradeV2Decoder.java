/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.DirectBuffer;


/**
 * V2 trade/fill event
 */
@SuppressWarnings("all")
public final class TradeV2Decoder
{
    public static final int BLOCK_LENGTH = 417;
    public static final int TEMPLATE_ID = 22;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final TradeV2Decoder parentMessage = this;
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

    public TradeV2Decoder wrap(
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

    public TradeV2Decoder wrapAndApplyHeader(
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

    public TradeV2Decoder sbeRewind()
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

    public static int tradeIdId()
    {
        return 1;
    }

    public static int tradeIdSinceVersion()
    {
        return 0;
    }

    public static int tradeIdEncodingOffset()
    {
        return 0;
    }

    public static int tradeIdEncodingLength()
    {
        return 32;
    }

    public static String tradeIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte tradeIdNullValue()
    {
        return (byte)0;
    }

    public static byte tradeIdMinValue()
    {
        return (byte)32;
    }

    public static byte tradeIdMaxValue()
    {
        return (byte)126;
    }

    public static int tradeIdLength()
    {
        return 32;
    }


    public byte tradeId(final int index)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String tradeIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getTradeId(final byte[] dst, final int dstOffset)
    {
        final int length = 32;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 0, dst, dstOffset, length);

        return length;
    }

    public String tradeId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 0, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getTradeId(final Appendable value)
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


    public static int clientOrderIdId()
    {
        return 2;
    }

    public static int clientOrderIdSinceVersion()
    {
        return 0;
    }

    public static int clientOrderIdEncodingOffset()
    {
        return 32;
    }

    public static int clientOrderIdEncodingLength()
    {
        return 8;
    }

    public static String clientOrderIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long clientOrderIdNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long clientOrderIdMinValue()
    {
        return 0x0L;
    }

    public static long clientOrderIdMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long clientOrderId()
    {
        return buffer.getLong(offset + 32, BYTE_ORDER);
    }


    public static int instrumentIdId()
    {
        return 3;
    }

    public static int instrumentIdSinceVersion()
    {
        return 0;
    }

    public static int instrumentIdEncodingOffset()
    {
        return 40;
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

        final int pos = offset + 40 + (index * 1);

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

        buffer.getBytes(offset + 40, dst, dstOffset, length);

        return length;
    }

    public String instrumentId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 40, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getInstrumentId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
        {
            final int c = buffer.getByte(offset + 40 + i) & 0xFF;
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


    public static int sideId()
    {
        return 4;
    }

    public static int sideSinceVersion()
    {
        return 0;
    }

    public static int sideEncodingOffset()
    {
        return 72;
    }

    public static int sideEncodingLength()
    {
        return 1;
    }

    public static String sideMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public short sideRaw()
    {
        return ((short)(buffer.getByte(offset + 72) & 0xFF));
    }

    public Side side()
    {
        return Side.get(((short)(buffer.getByte(offset + 72) & 0xFF)));
    }


    public static int priceId()
    {
        return 5;
    }

    public static int priceSinceVersion()
    {
        return 0;
    }

    public static int priceEncodingOffset()
    {
        return 73;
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
        return buffer.getDouble(offset + 73, BYTE_ORDER);
    }


    public static int qtyId()
    {
        return 6;
    }

    public static int qtySinceVersion()
    {
        return 0;
    }

    public static int qtyEncodingOffset()
    {
        return 81;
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
        return buffer.getInt(offset + 81, BYTE_ORDER);
    }


    public static int timestampId()
    {
        return 7;
    }

    public static int timestampSinceVersion()
    {
        return 0;
    }

    public static int timestampEncodingOffset()
    {
        return 85;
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
        return buffer.getLong(offset + 85, BYTE_ORDER);
    }


    public static int requestIdId()
    {
        return 8;
    }

    public static int requestIdSinceVersion()
    {
        return 0;
    }

    public static int requestIdEncodingOffset()
    {
        return 93;
    }

    public static int requestIdEncodingLength()
    {
        return 64;
    }

    public static String requestIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte requestIdNullValue()
    {
        return (byte)0;
    }

    public static byte requestIdMinValue()
    {
        return (byte)32;
    }

    public static byte requestIdMaxValue()
    {
        return (byte)126;
    }

    public static int requestIdLength()
    {
        return 64;
    }


    public byte requestId(final int index)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 93 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String requestIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getRequestId(final byte[] dst, final int dstOffset)
    {
        final int length = 64;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 93, dst, dstOffset, length);

        return length;
    }

    public String requestId()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 93, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getRequestId(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 93 + i) & 0xFF;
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


    public static int strategyKeyId()
    {
        return 9;
    }

    public static int strategyKeySinceVersion()
    {
        return 0;
    }

    public static int strategyKeyEncodingOffset()
    {
        return 157;
    }

    public static int strategyKeyEncodingLength()
    {
        return 64;
    }

    public static String strategyKeyMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte strategyKeyNullValue()
    {
        return (byte)0;
    }

    public static byte strategyKeyMinValue()
    {
        return (byte)32;
    }

    public static byte strategyKeyMaxValue()
    {
        return (byte)126;
    }

    public static int strategyKeyLength()
    {
        return 64;
    }


    public byte strategyKey(final int index)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 157 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String strategyKeyCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getStrategyKey(final byte[] dst, final int dstOffset)
    {
        final int length = 64;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 157, dst, dstOffset, length);

        return length;
    }

    public String strategyKey()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 157, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getStrategyKey(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 157 + i) & 0xFF;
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


    public static int accountIdId()
    {
        return 10;
    }

    public static int accountIdSinceVersion()
    {
        return 0;
    }

    public static int accountIdEncodingOffset()
    {
        return 221;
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

        final int pos = offset + 221 + (index * 1);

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

        buffer.getBytes(offset + 221, dst, dstOffset, length);

        return length;
    }

    public String accountId()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 221, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getAccountId(final Appendable value)
    {
        for (int i = 0; i < 16; ++i)
        {
            final int c = buffer.getByte(offset + 221 + i) & 0xFF;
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


    public static int bookIdId()
    {
        return 11;
    }

    public static int bookIdSinceVersion()
    {
        return 0;
    }

    public static int bookIdEncodingOffset()
    {
        return 237;
    }

    public static int bookIdEncodingLength()
    {
        return 36;
    }

    public static String bookIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte bookIdNullValue()
    {
        return (byte)0;
    }

    public static byte bookIdMinValue()
    {
        return (byte)32;
    }

    public static byte bookIdMaxValue()
    {
        return (byte)126;
    }

    public static int bookIdLength()
    {
        return 36;
    }


    public byte bookId(final int index)
    {
        if (index < 0 || index >= 36)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 237 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String bookIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getBookId(final byte[] dst, final int dstOffset)
    {
        final int length = 36;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 237, dst, dstOffset, length);

        return length;
    }

    public String bookId()
    {
        final byte[] dst = new byte[36];
        buffer.getBytes(offset + 237, dst, 0, 36);

        int end = 0;
        for (; end < 36 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getBookId(final Appendable value)
    {
        for (int i = 0; i < 36; ++i)
        {
            final int c = buffer.getByte(offset + 237 + i) & 0xFF;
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

        return 36;
    }


    public static int deploymentIdId()
    {
        return 12;
    }

    public static int deploymentIdSinceVersion()
    {
        return 0;
    }

    public static int deploymentIdEncodingOffset()
    {
        return 273;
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
        return buffer.getLong(offset + 273, BYTE_ORDER);
    }


    public static int deploymentGenerationId()
    {
        return 13;
    }

    public static int deploymentGenerationSinceVersion()
    {
        return 0;
    }

    public static int deploymentGenerationEncodingOffset()
    {
        return 281;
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
        return buffer.getLong(offset + 281, BYTE_ORDER);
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
        return 289;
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

        final int pos = offset + 289 + (index * 1);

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

        buffer.getBytes(offset + 289, dst, dstOffset, length);

        return length;
    }

    public String counterpartyId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 289, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getCounterpartyId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
        {
            final int c = buffer.getByte(offset + 289 + i) & 0xFF;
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
        return 15;
    }

    public static int exchangeSinceVersion()
    {
        return 0;
    }

    public static int exchangeEncodingOffset()
    {
        return 321;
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

        final int pos = offset + 321 + (index * 1);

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

        buffer.getBytes(offset + 321, dst, dstOffset, length);

        return length;
    }

    public String exchange()
    {
        final byte[] dst = new byte[8];
        buffer.getBytes(offset + 321, dst, 0, 8);

        int end = 0;
        for (; end < 8 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getExchange(final Appendable value)
    {
        for (int i = 0; i < 8; ++i)
        {
            final int c = buffer.getByte(offset + 321 + i) & 0xFF;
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


    public static int routeIdId()
    {
        return 16;
    }

    public static int routeIdSinceVersion()
    {
        return 0;
    }

    public static int routeIdEncodingOffset()
    {
        return 329;
    }

    public static int routeIdEncodingLength()
    {
        return 32;
    }

    public static String routeIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte routeIdNullValue()
    {
        return (byte)0;
    }

    public static byte routeIdMinValue()
    {
        return (byte)32;
    }

    public static byte routeIdMaxValue()
    {
        return (byte)126;
    }

    public static int routeIdLength()
    {
        return 32;
    }


    public byte routeId(final int index)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 329 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String routeIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getRouteId(final byte[] dst, final int dstOffset)
    {
        final int length = 32;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 329, dst, dstOffset, length);

        return length;
    }

    public String routeId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 329, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getRouteId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
        {
            final int c = buffer.getByte(offset + 329 + i) & 0xFF;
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
        return 361;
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
        return buffer.getLong(offset + 361, BYTE_ORDER);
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
        return 369;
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
        return buffer.getLong(offset + 369, BYTE_ORDER);
    }


    public static int environmentId()
    {
        return 19;
    }

    public static int environmentSinceVersion()
    {
        return 0;
    }

    public static int environmentEncodingOffset()
    {
        return 377;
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

        final int pos = offset + 377 + (index * 1);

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

        buffer.getBytes(offset + 377, dst, dstOffset, length);

        return length;
    }

    public String environment()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 377, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getEnvironment(final Appendable value)
    {
        for (int i = 0; i < 16; ++i)
        {
            final int c = buffer.getByte(offset + 377 + i) & 0xFF;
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


    public static int feeId()
    {
        return 30;
    }

    public static int feeSinceVersion()
    {
        return 0;
    }

    public static int feeEncodingOffset()
    {
        return 393;
    }

    public static int feeEncodingLength()
    {
        return 8;
    }

    public static String feeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double feeNullValue()
    {
        return Double.NaN;
    }

    public static double feeMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double feeMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double fee()
    {
        return buffer.getDouble(offset + 393, BYTE_ORDER);
    }


    public static int sourceSessionIdId()
    {
        return 31;
    }

    public static int sourceSessionIdSinceVersion()
    {
        return 0;
    }

    public static int sourceSessionIdEncodingOffset()
    {
        return 401;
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
        return buffer.getLong(offset + 401, BYTE_ORDER);
    }


    public static int sourcePublicationEpochId()
    {
        return 32;
    }

    public static int sourcePublicationEpochSinceVersion()
    {
        return 0;
    }

    public static int sourcePublicationEpochEncodingOffset()
    {
        return 409;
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
        return buffer.getLong(offset + 409, BYTE_ORDER);
    }


    public String toString()
    {
        if (null == buffer)
        {
            return "";
        }

        final TradeV2Decoder decoder = new TradeV2Decoder();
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
        builder.append("[TradeV2](sbeTemplateId=");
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
        builder.append("tradeId=");
        for (int i = 0; i < tradeIdLength() && this.tradeId(i) > 0; i++)
        {
            builder.append((char)this.tradeId(i));
        }
        builder.append('|');
        builder.append("clientOrderId=");
        builder.append(this.clientOrderId());
        builder.append('|');
        builder.append("instrumentId=");
        for (int i = 0; i < instrumentIdLength() && this.instrumentId(i) > 0; i++)
        {
            builder.append((char)this.instrumentId(i));
        }
        builder.append('|');
        builder.append("side=");
        builder.append(this.side());
        builder.append('|');
        builder.append("price=");
        builder.append(this.price());
        builder.append('|');
        builder.append("qty=");
        builder.append(this.qty());
        builder.append('|');
        builder.append("timestamp=");
        builder.append(this.timestamp());
        builder.append('|');
        builder.append("requestId=");
        for (int i = 0; i < requestIdLength() && this.requestId(i) > 0; i++)
        {
            builder.append((char)this.requestId(i));
        }
        builder.append('|');
        builder.append("strategyKey=");
        for (int i = 0; i < strategyKeyLength() && this.strategyKey(i) > 0; i++)
        {
            builder.append((char)this.strategyKey(i));
        }
        builder.append('|');
        builder.append("accountId=");
        for (int i = 0; i < accountIdLength() && this.accountId(i) > 0; i++)
        {
            builder.append((char)this.accountId(i));
        }
        builder.append('|');
        builder.append("bookId=");
        for (int i = 0; i < bookIdLength() && this.bookId(i) > 0; i++)
        {
            builder.append((char)this.bookId(i));
        }
        builder.append('|');
        builder.append("deploymentId=");
        builder.append(this.deploymentId());
        builder.append('|');
        builder.append("deploymentGeneration=");
        builder.append(this.deploymentGeneration());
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
        builder.append("routeId=");
        for (int i = 0; i < routeIdLength() && this.routeId(i) > 0; i++)
        {
            builder.append((char)this.routeId(i));
        }
        builder.append('|');
        builder.append("orderEpoch=");
        builder.append(this.orderEpoch());
        builder.append('|');
        builder.append("fencingToken=");
        builder.append(this.fencingToken());
        builder.append('|');
        builder.append("environment=");
        for (int i = 0; i < environmentLength() && this.environment(i) > 0; i++)
        {
            builder.append((char)this.environment(i));
        }
        builder.append('|');
        builder.append("fee=");
        builder.append(this.fee());
        builder.append('|');
        builder.append("sourceSessionId=");
        builder.append(this.sourceSessionId());
        builder.append('|');
        builder.append("sourcePublicationEpoch=");
        builder.append(this.sourcePublicationEpoch());

        limit(originalLimit);

        return builder;
    }
    
    public TradeV2Decoder sbeSkip()
    {
        sbeRewind();

        return this;
    }
}
