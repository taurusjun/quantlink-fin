/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * V2 order status update
 */
@SuppressWarnings("all")
public final class OrderUpdateV2Encoder
{
    public static final int BLOCK_LENGTH = 461;
    public static final int TEMPLATE_ID = 21;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final OrderUpdateV2Encoder parentMessage = this;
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

    public OrderUpdateV2Encoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public OrderUpdateV2Encoder wrapAndApplyHeader(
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

    public OrderUpdateV2Encoder clientOrderId(final long value)
    {
        buffer.putLong(offset + 0, value, BYTE_ORDER);
        return this;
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


    public OrderUpdateV2Encoder exchangeOrderId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 8 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String exchangeOrderIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderUpdateV2Encoder putExchangeOrderId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 8, src, srcOffset, length);

        return this;
    }

    public OrderUpdateV2Encoder exchangeOrderId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 8, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 8 + start, (byte)0);
        }

        return this;
    }

    public OrderUpdateV2Encoder exchangeOrderId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 8, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 8 + start, (byte)0);
        }

        return this;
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

    public OrderUpdateV2Encoder status(final OrderStatus value)
    {
        buffer.putByte(offset + 40, (byte)value.value());
        return this;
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

    public OrderUpdateV2Encoder filledQty(final int value)
    {
        buffer.putInt(offset + 41, value, BYTE_ORDER);
        return this;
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

    public OrderUpdateV2Encoder remainingQty(final int value)
    {
        buffer.putInt(offset + 45, value, BYTE_ORDER);
        return this;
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

    public OrderUpdateV2Encoder avgPrice(final double value)
    {
        buffer.putDouble(offset + 49, value, BYTE_ORDER);
        return this;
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


    public OrderUpdateV2Encoder reason(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 57 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String reasonCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderUpdateV2Encoder putReason(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 57, src, srcOffset, length);

        return this;
    }

    public OrderUpdateV2Encoder reason(final String src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 57, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 57 + start, (byte)0);
        }

        return this;
    }

    public OrderUpdateV2Encoder reason(final CharSequence src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 57, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 57 + start, (byte)0);
        }

        return this;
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

    public OrderUpdateV2Encoder timestamp(final long value)
    {
        buffer.putLong(offset + 121, value, BYTE_ORDER);
        return this;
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


    public OrderUpdateV2Encoder requestId(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 129 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String requestIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderUpdateV2Encoder putRequestId(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 129, src, srcOffset, length);

        return this;
    }

    public OrderUpdateV2Encoder requestId(final String src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 129, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 129 + start, (byte)0);
        }

        return this;
    }

    public OrderUpdateV2Encoder requestId(final CharSequence src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 129, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 129 + start, (byte)0);
        }

        return this;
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


    public OrderUpdateV2Encoder strategyKey(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 193 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String strategyKeyCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderUpdateV2Encoder putStrategyKey(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 193, src, srcOffset, length);

        return this;
    }

    public OrderUpdateV2Encoder strategyKey(final String src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 193, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 193 + start, (byte)0);
        }

        return this;
    }

    public OrderUpdateV2Encoder strategyKey(final CharSequence src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 193, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 193 + start, (byte)0);
        }

        return this;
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

    public OrderUpdateV2Encoder sequence(final long value)
    {
        buffer.putLong(offset + 257, value, BYTE_ORDER);
        return this;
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


    public OrderUpdateV2Encoder accountId(final int index, final byte value)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 265 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String accountIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderUpdateV2Encoder putAccountId(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 265, src, srcOffset, length);

        return this;
    }

    public OrderUpdateV2Encoder accountId(final String src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 265, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 265 + start, (byte)0);
        }

        return this;
    }

    public OrderUpdateV2Encoder accountId(final CharSequence src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 265, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 265 + start, (byte)0);
        }

        return this;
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


    public OrderUpdateV2Encoder bookId(final int index, final byte value)
    {
        if (index < 0 || index >= 36)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 281 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String bookIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderUpdateV2Encoder putBookId(final byte[] src, final int srcOffset)
    {
        final int length = 36;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 281, src, srcOffset, length);

        return this;
    }

    public OrderUpdateV2Encoder bookId(final String src)
    {
        final int length = 36;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 281, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 281 + start, (byte)0);
        }

        return this;
    }

    public OrderUpdateV2Encoder bookId(final CharSequence src)
    {
        final int length = 36;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 281, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 281 + start, (byte)0);
        }

        return this;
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

    public OrderUpdateV2Encoder deploymentId(final long value)
    {
        buffer.putLong(offset + 317, value, BYTE_ORDER);
        return this;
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

    public OrderUpdateV2Encoder deploymentGeneration(final long value)
    {
        buffer.putLong(offset + 325, value, BYTE_ORDER);
        return this;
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


    public OrderUpdateV2Encoder counterpartyId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 333 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String counterpartyIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderUpdateV2Encoder putCounterpartyId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 333, src, srcOffset, length);

        return this;
    }

    public OrderUpdateV2Encoder counterpartyId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 333, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 333 + start, (byte)0);
        }

        return this;
    }

    public OrderUpdateV2Encoder counterpartyId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 333, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 333 + start, (byte)0);
        }

        return this;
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


    public OrderUpdateV2Encoder exchange(final int index, final byte value)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 365 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String exchangeCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderUpdateV2Encoder putExchange(final byte[] src, final int srcOffset)
    {
        final int length = 8;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 365, src, srcOffset, length);

        return this;
    }

    public OrderUpdateV2Encoder exchange(final String src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 365, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 365 + start, (byte)0);
        }

        return this;
    }

    public OrderUpdateV2Encoder exchange(final CharSequence src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 365, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 365 + start, (byte)0);
        }

        return this;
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


    public OrderUpdateV2Encoder routeId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 373 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String routeIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderUpdateV2Encoder putRouteId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 373, src, srcOffset, length);

        return this;
    }

    public OrderUpdateV2Encoder routeId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 373, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 373 + start, (byte)0);
        }

        return this;
    }

    public OrderUpdateV2Encoder routeId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 373, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 373 + start, (byte)0);
        }

        return this;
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

    public OrderUpdateV2Encoder orderEpoch(final long value)
    {
        buffer.putLong(offset + 405, value, BYTE_ORDER);
        return this;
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

    public OrderUpdateV2Encoder fencingToken(final long value)
    {
        buffer.putLong(offset + 413, value, BYTE_ORDER);
        return this;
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


    public OrderUpdateV2Encoder environment(final int index, final byte value)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 421 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String environmentCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderUpdateV2Encoder putEnvironment(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 421, src, srcOffset, length);

        return this;
    }

    public OrderUpdateV2Encoder environment(final String src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 421, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 421 + start, (byte)0);
        }

        return this;
    }

    public OrderUpdateV2Encoder environment(final CharSequence src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 421, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 421 + start, (byte)0);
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

    public OrderUpdateV2Encoder sourceSessionId(final long value)
    {
        buffer.putLong(offset + 437, value, BYTE_ORDER);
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

    public OrderUpdateV2Encoder sourcePublicationEpoch(final long value)
    {
        buffer.putLong(offset + 445, value, BYTE_ORDER);
        return this;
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

    public OrderUpdateV2Encoder eventTime(final long value)
    {
        buffer.putLong(offset + 453, value, BYTE_ORDER);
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

        final OrderUpdateV2Decoder decoder = new OrderUpdateV2Decoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
