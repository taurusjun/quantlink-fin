/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.DirectBuffer;


/**
 * V2 order status update
 */
@SuppressWarnings("all")
public final class OrderUpdateV2Decoder
{
    public static final int BLOCK_LENGTH = 461;
    public static final int TEMPLATE_ID = 21;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final OrderUpdateV2Decoder parentMessage = this;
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

    public OrderUpdateV2Decoder wrap(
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

    public OrderUpdateV2Decoder wrapAndApplyHeader(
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

    public OrderUpdateV2Decoder sbeRewind()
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

    public static int clientOrderIdId()
    {
        return 1;
    }

    public static int clientOrderIdSinceVersion()
    {
        return 0;
    }

    public static int clientOrderIdEncodingOffset()
    {
        return 0;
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
        return buffer.getLong(offset + 0, BYTE_ORDER);
    }


    public static int exchangeOrderIdId()
    {
        return 2;
    }

    public static int exchangeOrderIdSinceVersion()
    {
        return 0;
    }

    public static int exchangeOrderIdEncodingOffset()
    {
        return 8;
    }

    public static int exchangeOrderIdEncodingLength()
    {
        return 32;
    }

    public static String exchangeOrderIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte exchangeOrderIdNullValue()
    {
        return (byte)0;
    }

    public static byte exchangeOrderIdMinValue()
    {
        return (byte)32;
    }

    public static byte exchangeOrderIdMaxValue()
    {
        return (byte)126;
    }

    public static int exchangeOrderIdLength()
    {
        return 32;
    }


    public byte exchangeOrderId(final int index)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 8 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String exchangeOrderIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getExchangeOrderId(final byte[] dst, final int dstOffset)
    {
        final int length = 32;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 8, dst, dstOffset, length);

        return length;
    }

    public String exchangeOrderId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 8, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getExchangeOrderId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
        {
            final int c = buffer.getByte(offset + 8 + i) & 0xFF;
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


    public static int statusId()
    {
        return 3;
    }

    public static int statusSinceVersion()
    {
        return 0;
    }

    public static int statusEncodingOffset()
    {
        return 40;
    }

    public static int statusEncodingLength()
    {
        return 1;
    }

    public static String statusMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public short statusRaw()
    {
        return ((short)(buffer.getByte(offset + 40) & 0xFF));
    }

    public OrderStatus status()
    {
        return OrderStatus.get(((short)(buffer.getByte(offset + 40) & 0xFF)));
    }


    public static int filledQtyId()
    {
        return 4;
    }

    public static int filledQtySinceVersion()
    {
        return 0;
    }

    public static int filledQtyEncodingOffset()
    {
        return 41;
    }

    public static int filledQtyEncodingLength()
    {
        return 4;
    }

    public static String filledQtyMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int filledQtyNullValue()
    {
        return -2147483648;
    }

    public static int filledQtyMinValue()
    {
        return -2147483647;
    }

    public static int filledQtyMaxValue()
    {
        return 2147483647;
    }

    public int filledQty()
    {
        return buffer.getInt(offset + 41, BYTE_ORDER);
    }


    public static int remainingQtyId()
    {
        return 5;
    }

    public static int remainingQtySinceVersion()
    {
        return 0;
    }

    public static int remainingQtyEncodingOffset()
    {
        return 45;
    }

    public static int remainingQtyEncodingLength()
    {
        return 4;
    }

    public static String remainingQtyMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int remainingQtyNullValue()
    {
        return -2147483648;
    }

    public static int remainingQtyMinValue()
    {
        return -2147483647;
    }

    public static int remainingQtyMaxValue()
    {
        return 2147483647;
    }

    public int remainingQty()
    {
        return buffer.getInt(offset + 45, BYTE_ORDER);
    }


    public static int avgPriceId()
    {
        return 6;
    }

    public static int avgPriceSinceVersion()
    {
        return 0;
    }

    public static int avgPriceEncodingOffset()
    {
        return 49;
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
        return buffer.getDouble(offset + 49, BYTE_ORDER);
    }


    public static int reasonId()
    {
        return 7;
    }

    public static int reasonSinceVersion()
    {
        return 0;
    }

    public static int reasonEncodingOffset()
    {
        return 57;
    }

    public static int reasonEncodingLength()
    {
        return 64;
    }

    public static String reasonMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte reasonNullValue()
    {
        return (byte)0;
    }

    public static byte reasonMinValue()
    {
        return (byte)32;
    }

    public static byte reasonMaxValue()
    {
        return (byte)126;
    }

    public static int reasonLength()
    {
        return 64;
    }


    public byte reason(final int index)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 57 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String reasonCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getReason(final byte[] dst, final int dstOffset)
    {
        final int length = 64;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 57, dst, dstOffset, length);

        return length;
    }

    public String reason()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 57, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getReason(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 57 + i) & 0xFF;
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


    public static int timestampId()
    {
        return 8;
    }

    public static int timestampSinceVersion()
    {
        return 0;
    }

    public static int timestampEncodingOffset()
    {
        return 121;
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
        return buffer.getLong(offset + 121, BYTE_ORDER);
    }


    public static int requestIdId()
    {
        return 9;
    }

    public static int requestIdSinceVersion()
    {
        return 0;
    }

    public static int requestIdEncodingOffset()
    {
        return 129;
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

        final int pos = offset + 129 + (index * 1);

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

        buffer.getBytes(offset + 129, dst, dstOffset, length);

        return length;
    }

    public String requestId()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 129, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getRequestId(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 129 + i) & 0xFF;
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
        return 10;
    }

    public static int strategyKeySinceVersion()
    {
        return 0;
    }

    public static int strategyKeyEncodingOffset()
    {
        return 193;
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

        final int pos = offset + 193 + (index * 1);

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

        buffer.getBytes(offset + 193, dst, dstOffset, length);

        return length;
    }

    public String strategyKey()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 193, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getStrategyKey(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 193 + i) & 0xFF;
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


    public static int sequenceId()
    {
        return 11;
    }

    public static int sequenceSinceVersion()
    {
        return 0;
    }

    public static int sequenceEncodingOffset()
    {
        return 257;
    }

    public static int sequenceEncodingLength()
    {
        return 8;
    }

    public static String sequenceMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long sequenceNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long sequenceMinValue()
    {
        return 0x0L;
    }

    public static long sequenceMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long sequence()
    {
        return buffer.getLong(offset + 257, BYTE_ORDER);
    }


    public static int accountIdId()
    {
        return 12;
    }

    public static int accountIdSinceVersion()
    {
        return 0;
    }

    public static int accountIdEncodingOffset()
    {
        return 265;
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

        final int pos = offset + 265 + (index * 1);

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

        buffer.getBytes(offset + 265, dst, dstOffset, length);

        return length;
    }

    public String accountId()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 265, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getAccountId(final Appendable value)
    {
        for (int i = 0; i < 16; ++i)
        {
            final int c = buffer.getByte(offset + 265 + i) & 0xFF;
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
        return 13;
    }

    public static int bookIdSinceVersion()
    {
        return 0;
    }

    public static int bookIdEncodingOffset()
    {
        return 281;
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

        final int pos = offset + 281 + (index * 1);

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

        buffer.getBytes(offset + 281, dst, dstOffset, length);

        return length;
    }

    public String bookId()
    {
        final byte[] dst = new byte[36];
        buffer.getBytes(offset + 281, dst, 0, 36);

        int end = 0;
        for (; end < 36 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getBookId(final Appendable value)
    {
        for (int i = 0; i < 36; ++i)
        {
            final int c = buffer.getByte(offset + 281 + i) & 0xFF;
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
        return 14;
    }

    public static int deploymentIdSinceVersion()
    {
        return 0;
    }

    public static int deploymentIdEncodingOffset()
    {
        return 317;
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
        return buffer.getLong(offset + 317, BYTE_ORDER);
    }


    public static int deploymentGenerationId()
    {
        return 15;
    }

    public static int deploymentGenerationSinceVersion()
    {
        return 0;
    }

    public static int deploymentGenerationEncodingOffset()
    {
        return 325;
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
        return buffer.getLong(offset + 325, BYTE_ORDER);
    }


    public static int counterpartyIdId()
    {
        return 16;
    }

    public static int counterpartyIdSinceVersion()
    {
        return 0;
    }

    public static int counterpartyIdEncodingOffset()
    {
        return 333;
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

        final int pos = offset + 333 + (index * 1);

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

        buffer.getBytes(offset + 333, dst, dstOffset, length);

        return length;
    }

    public String counterpartyId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 333, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getCounterpartyId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
        {
            final int c = buffer.getByte(offset + 333 + i) & 0xFF;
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
        return 17;
    }

    public static int exchangeSinceVersion()
    {
        return 0;
    }

    public static int exchangeEncodingOffset()
    {
        return 365;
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

        final int pos = offset + 365 + (index * 1);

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

        buffer.getBytes(offset + 365, dst, dstOffset, length);

        return length;
    }

    public String exchange()
    {
        final byte[] dst = new byte[8];
        buffer.getBytes(offset + 365, dst, 0, 8);

        int end = 0;
        for (; end < 8 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getExchange(final Appendable value)
    {
        for (int i = 0; i < 8; ++i)
        {
            final int c = buffer.getByte(offset + 365 + i) & 0xFF;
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
        return 18;
    }

    public static int routeIdSinceVersion()
    {
        return 0;
    }

    public static int routeIdEncodingOffset()
    {
        return 373;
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

        final int pos = offset + 373 + (index * 1);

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

        buffer.getBytes(offset + 373, dst, dstOffset, length);

        return length;
    }

    public String routeId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 373, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getRouteId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
        {
            final int c = buffer.getByte(offset + 373 + i) & 0xFF;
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
        return 19;
    }

    public static int orderEpochSinceVersion()
    {
        return 0;
    }

    public static int orderEpochEncodingOffset()
    {
        return 405;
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
        return buffer.getLong(offset + 405, BYTE_ORDER);
    }


    public static int fencingTokenId()
    {
        return 20;
    }

    public static int fencingTokenSinceVersion()
    {
        return 0;
    }

    public static int fencingTokenEncodingOffset()
    {
        return 413;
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
        return buffer.getLong(offset + 413, BYTE_ORDER);
    }


    public static int environmentId()
    {
        return 21;
    }

    public static int environmentSinceVersion()
    {
        return 0;
    }

    public static int environmentEncodingOffset()
    {
        return 421;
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

        final int pos = offset + 421 + (index * 1);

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

        buffer.getBytes(offset + 421, dst, dstOffset, length);

        return length;
    }

    public String environment()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 421, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getEnvironment(final Appendable value)
    {
        for (int i = 0; i < 16; ++i)
        {
            final int c = buffer.getByte(offset + 421 + i) & 0xFF;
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
        return 437;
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
        return buffer.getLong(offset + 437, BYTE_ORDER);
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
        return 445;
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
        return buffer.getLong(offset + 445, BYTE_ORDER);
    }


    public static int eventTimeId()
    {
        return 32;
    }

    public static int eventTimeSinceVersion()
    {
        return 0;
    }

    public static int eventTimeEncodingOffset()
    {
        return 453;
    }

    public static int eventTimeEncodingLength()
    {
        return 8;
    }

    public static String eventTimeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long eventTimeNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long eventTimeMinValue()
    {
        return 0x0L;
    }

    public static long eventTimeMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long eventTime()
    {
        return buffer.getLong(offset + 453, BYTE_ORDER);
    }


    public String toString()
    {
        if (null == buffer)
        {
            return "";
        }

        final OrderUpdateV2Decoder decoder = new OrderUpdateV2Decoder();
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
        builder.append("[OrderUpdateV2](sbeTemplateId=");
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
        builder.append("clientOrderId=");
        builder.append(this.clientOrderId());
        builder.append('|');
        builder.append("exchangeOrderId=");
        for (int i = 0; i < exchangeOrderIdLength() && this.exchangeOrderId(i) > 0; i++)
        {
            builder.append((char)this.exchangeOrderId(i));
        }
        builder.append('|');
        builder.append("status=");
        builder.append(this.status());
        builder.append('|');
        builder.append("filledQty=");
        builder.append(this.filledQty());
        builder.append('|');
        builder.append("remainingQty=");
        builder.append(this.remainingQty());
        builder.append('|');
        builder.append("avgPrice=");
        builder.append(this.avgPrice());
        builder.append('|');
        builder.append("reason=");
        for (int i = 0; i < reasonLength() && this.reason(i) > 0; i++)
        {
            builder.append((char)this.reason(i));
        }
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
        builder.append("sequence=");
        builder.append(this.sequence());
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
        builder.append("sourceSessionId=");
        builder.append(this.sourceSessionId());
        builder.append('|');
        builder.append("sourcePublicationEpoch=");
        builder.append(this.sourcePublicationEpoch());
        builder.append('|');
        builder.append("eventTime=");
        builder.append(this.eventTime());

        limit(originalLimit);

        return builder;
    }
    
    public OrderUpdateV2Decoder sbeSkip()
    {
        sbeRewind();

        return this;
    }
}
