/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * V2 new order request
 */
@SuppressWarnings("all")
public final class OrderRequestV2Encoder
{
    public static final int BLOCK_LENGTH = 416;
    public static final int TEMPLATE_ID = 20;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final OrderRequestV2Encoder parentMessage = this;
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

    public OrderRequestV2Encoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public OrderRequestV2Encoder wrapAndApplyHeader(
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

    public OrderRequestV2Encoder clientOrderId(final long value)
    {
        buffer.putLong(offset + 0, value, BYTE_ORDER);
        return this;
    }


    public static int instrumentIdId()
    {
        return 2;
    }

    public static int instrumentIdSinceVersion()
    {
        return 0;
    }

    public static int instrumentIdEncodingOffset()
    {
        return 8;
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


    public OrderRequestV2Encoder instrumentId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 8 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String instrumentIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderRequestV2Encoder putInstrumentId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 8, src, srcOffset, length);

        return this;
    }

    public OrderRequestV2Encoder instrumentId(final String src)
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

    public OrderRequestV2Encoder instrumentId(final CharSequence src)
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

    public static int sideId()
    {
        return 3;
    }

    public static int sideSinceVersion()
    {
        return 0;
    }

    public static int sideEncodingOffset()
    {
        return 40;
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

    public OrderRequestV2Encoder side(final Side value)
    {
        buffer.putByte(offset + 40, (byte)value.value());
        return this;
    }

    public static int offsetFlagId()
    {
        return 4;
    }

    public static int offsetFlagSinceVersion()
    {
        return 0;
    }

    public static int offsetFlagEncodingOffset()
    {
        return 41;
    }

    public static int offsetFlagEncodingLength()
    {
        return 1;
    }

    public static String offsetFlagMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public OrderRequestV2Encoder offsetFlag(final Offset value)
    {
        buffer.putByte(offset + 41, (byte)value.value());
        return this;
    }

    public static int orderTypeId()
    {
        return 5;
    }

    public static int orderTypeSinceVersion()
    {
        return 0;
    }

    public static int orderTypeEncodingOffset()
    {
        return 42;
    }

    public static int orderTypeEncodingLength()
    {
        return 1;
    }

    public static String orderTypeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public OrderRequestV2Encoder orderType(final OrderType value)
    {
        buffer.putByte(offset + 42, (byte)value.value());
        return this;
    }

    public static int timeInForceId()
    {
        return 6;
    }

    public static int timeInForceSinceVersion()
    {
        return 0;
    }

    public static int timeInForceEncodingOffset()
    {
        return 43;
    }

    public static int timeInForceEncodingLength()
    {
        return 1;
    }

    public static String timeInForceMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public OrderRequestV2Encoder timeInForce(final TimeInForce value)
    {
        buffer.putByte(offset + 43, (byte)value.value());
        return this;
    }

    public static int priceId()
    {
        return 7;
    }

    public static int priceSinceVersion()
    {
        return 0;
    }

    public static int priceEncodingOffset()
    {
        return 44;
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

    public OrderRequestV2Encoder price(final double value)
    {
        buffer.putDouble(offset + 44, value, BYTE_ORDER);
        return this;
    }


    public static int qtyId()
    {
        return 8;
    }

    public static int qtySinceVersion()
    {
        return 0;
    }

    public static int qtyEncodingOffset()
    {
        return 52;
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

    public OrderRequestV2Encoder qty(final int value)
    {
        buffer.putInt(offset + 52, value, BYTE_ORDER);
        return this;
    }


    public static int accountIdId()
    {
        return 9;
    }

    public static int accountIdSinceVersion()
    {
        return 0;
    }

    public static int accountIdEncodingOffset()
    {
        return 56;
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


    public OrderRequestV2Encoder accountId(final int index, final byte value)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 56 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String accountIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderRequestV2Encoder putAccountId(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 56, src, srcOffset, length);

        return this;
    }

    public OrderRequestV2Encoder accountId(final String src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 56, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 56 + start, (byte)0);
        }

        return this;
    }

    public OrderRequestV2Encoder accountId(final CharSequence src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 56, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 56 + start, (byte)0);
        }

        return this;
    }

    public static int strategyIdId()
    {
        return 10;
    }

    public static int strategyIdSinceVersion()
    {
        return 0;
    }

    public static int strategyIdEncodingOffset()
    {
        return 72;
    }

    public static int strategyIdEncodingLength()
    {
        return 4;
    }

    public static String strategyIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int strategyIdNullValue()
    {
        return -2147483648;
    }

    public static int strategyIdMinValue()
    {
        return -2147483647;
    }

    public static int strategyIdMaxValue()
    {
        return 2147483647;
    }

    public OrderRequestV2Encoder strategyId(final int value)
    {
        buffer.putInt(offset + 72, value, BYTE_ORDER);
        return this;
    }


    public static int timestampId()
    {
        return 11;
    }

    public static int timestampSinceVersion()
    {
        return 0;
    }

    public static int timestampEncodingOffset()
    {
        return 76;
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

    public OrderRequestV2Encoder timestamp(final long value)
    {
        buffer.putLong(offset + 76, value, BYTE_ORDER);
        return this;
    }


    public static int targetAgentIdId()
    {
        return 12;
    }

    public static int targetAgentIdSinceVersion()
    {
        return 0;
    }

    public static int targetAgentIdEncodingOffset()
    {
        return 84;
    }

    public static int targetAgentIdEncodingLength()
    {
        return 32;
    }

    public static String targetAgentIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte targetAgentIdNullValue()
    {
        return (byte)0;
    }

    public static byte targetAgentIdMinValue()
    {
        return (byte)32;
    }

    public static byte targetAgentIdMaxValue()
    {
        return (byte)126;
    }

    public static int targetAgentIdLength()
    {
        return 32;
    }


    public OrderRequestV2Encoder targetAgentId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 84 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String targetAgentIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderRequestV2Encoder putTargetAgentId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 84, src, srcOffset, length);

        return this;
    }

    public OrderRequestV2Encoder targetAgentId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 84, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 84 + start, (byte)0);
        }

        return this;
    }

    public OrderRequestV2Encoder targetAgentId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 84, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 84 + start, (byte)0);
        }

        return this;
    }

    public static int routeIdId()
    {
        return 13;
    }

    public static int routeIdSinceVersion()
    {
        return 0;
    }

    public static int routeIdEncodingOffset()
    {
        return 116;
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


    public OrderRequestV2Encoder routeId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 116 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String routeIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderRequestV2Encoder putRouteId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 116, src, srcOffset, length);

        return this;
    }

    public OrderRequestV2Encoder routeId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 116, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 116 + start, (byte)0);
        }

        return this;
    }

    public OrderRequestV2Encoder routeId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 116, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 116 + start, (byte)0);
        }

        return this;
    }

    public static int fencingTokenId()
    {
        return 14;
    }

    public static int fencingTokenSinceVersion()
    {
        return 0;
    }

    public static int fencingTokenEncodingOffset()
    {
        return 148;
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

    public OrderRequestV2Encoder fencingToken(final long value)
    {
        buffer.putLong(offset + 148, value, BYTE_ORDER);
        return this;
    }


    public static int requestIdId()
    {
        return 15;
    }

    public static int requestIdSinceVersion()
    {
        return 0;
    }

    public static int requestIdEncodingOffset()
    {
        return 156;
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


    public OrderRequestV2Encoder requestId(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 156 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String requestIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderRequestV2Encoder putRequestId(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 156, src, srcOffset, length);

        return this;
    }

    public OrderRequestV2Encoder requestId(final String src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 156, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 156 + start, (byte)0);
        }

        return this;
    }

    public OrderRequestV2Encoder requestId(final CharSequence src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 156, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 156 + start, (byte)0);
        }

        return this;
    }

    public static int strategyKeyId()
    {
        return 16;
    }

    public static int strategyKeySinceVersion()
    {
        return 0;
    }

    public static int strategyKeyEncodingOffset()
    {
        return 220;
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


    public OrderRequestV2Encoder strategyKey(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 220 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String strategyKeyCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderRequestV2Encoder putStrategyKey(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 220, src, srcOffset, length);

        return this;
    }

    public OrderRequestV2Encoder strategyKey(final String src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 220, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 220 + start, (byte)0);
        }

        return this;
    }

    public OrderRequestV2Encoder strategyKey(final CharSequence src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 220, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 220 + start, (byte)0);
        }

        return this;
    }

    public static int bookIdId()
    {
        return 17;
    }

    public static int bookIdSinceVersion()
    {
        return 0;
    }

    public static int bookIdEncodingOffset()
    {
        return 284;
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


    public OrderRequestV2Encoder bookId(final int index, final byte value)
    {
        if (index < 0 || index >= 36)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 284 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String bookIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderRequestV2Encoder putBookId(final byte[] src, final int srcOffset)
    {
        final int length = 36;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 284, src, srcOffset, length);

        return this;
    }

    public OrderRequestV2Encoder bookId(final String src)
    {
        final int length = 36;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 284, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 284 + start, (byte)0);
        }

        return this;
    }

    public OrderRequestV2Encoder bookId(final CharSequence src)
    {
        final int length = 36;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 284, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 284 + start, (byte)0);
        }

        return this;
    }

    public static int counterpartyIdId()
    {
        return 18;
    }

    public static int counterpartyIdSinceVersion()
    {
        return 0;
    }

    public static int counterpartyIdEncodingOffset()
    {
        return 320;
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


    public OrderRequestV2Encoder counterpartyId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 320 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String counterpartyIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderRequestV2Encoder putCounterpartyId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 320, src, srcOffset, length);

        return this;
    }

    public OrderRequestV2Encoder counterpartyId(final String src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 320, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 320 + start, (byte)0);
        }

        return this;
    }

    public OrderRequestV2Encoder counterpartyId(final CharSequence src)
    {
        final int length = 32;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 320, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 320 + start, (byte)0);
        }

        return this;
    }

    public static int exchangeId()
    {
        return 19;
    }

    public static int exchangeSinceVersion()
    {
        return 0;
    }

    public static int exchangeEncodingOffset()
    {
        return 352;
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


    public OrderRequestV2Encoder exchange(final int index, final byte value)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 352 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String exchangeCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderRequestV2Encoder putExchange(final byte[] src, final int srcOffset)
    {
        final int length = 8;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 352, src, srcOffset, length);

        return this;
    }

    public OrderRequestV2Encoder exchange(final String src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 352, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 352 + start, (byte)0);
        }

        return this;
    }

    public OrderRequestV2Encoder exchange(final CharSequence src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 352, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 352 + start, (byte)0);
        }

        return this;
    }

    public static int deploymentIdId()
    {
        return 20;
    }

    public static int deploymentIdSinceVersion()
    {
        return 0;
    }

    public static int deploymentIdEncodingOffset()
    {
        return 360;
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

    public OrderRequestV2Encoder deploymentId(final long value)
    {
        buffer.putLong(offset + 360, value, BYTE_ORDER);
        return this;
    }


    public static int deploymentGenerationId()
    {
        return 21;
    }

    public static int deploymentGenerationSinceVersion()
    {
        return 0;
    }

    public static int deploymentGenerationEncodingOffset()
    {
        return 368;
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

    public OrderRequestV2Encoder deploymentGeneration(final long value)
    {
        buffer.putLong(offset + 368, value, BYTE_ORDER);
        return this;
    }


    public static int orderEpochId()
    {
        return 22;
    }

    public static int orderEpochSinceVersion()
    {
        return 0;
    }

    public static int orderEpochEncodingOffset()
    {
        return 376;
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

    public OrderRequestV2Encoder orderEpoch(final long value)
    {
        buffer.putLong(offset + 376, value, BYTE_ORDER);
        return this;
    }


    public static int environmentId()
    {
        return 23;
    }

    public static int environmentSinceVersion()
    {
        return 0;
    }

    public static int environmentEncodingOffset()
    {
        return 384;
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


    public OrderRequestV2Encoder environment(final int index, final byte value)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 384 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String environmentCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public OrderRequestV2Encoder putEnvironment(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 384, src, srcOffset, length);

        return this;
    }

    public OrderRequestV2Encoder environment(final String src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 384, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 384 + start, (byte)0);
        }

        return this;
    }

    public OrderRequestV2Encoder environment(final CharSequence src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 384, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 384 + start, (byte)0);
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
        return 400;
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

    public OrderRequestV2Encoder sourceSessionId(final long value)
    {
        buffer.putLong(offset + 400, value, BYTE_ORDER);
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
        return 408;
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

    public OrderRequestV2Encoder sourcePublicationEpoch(final long value)
    {
        buffer.putLong(offset + 408, value, BYTE_ORDER);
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

        final OrderRequestV2Decoder decoder = new OrderRequestV2Decoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
