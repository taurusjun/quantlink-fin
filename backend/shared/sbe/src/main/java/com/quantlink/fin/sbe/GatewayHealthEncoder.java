/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * Gateway health and liveness
 */
@SuppressWarnings("all")
public final class GatewayHealthEncoder
{
    public static final int BLOCK_LENGTH = 177;
    public static final int TEMPLATE_ID = 8;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final GatewayHealthEncoder parentMessage = this;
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

    public GatewayHealthEncoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public GatewayHealthEncoder wrapAndApplyHeader(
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

    public static int gatewayIdId()
    {
        return 1;
    }

    public static int gatewayIdSinceVersion()
    {
        return 0;
    }

    public static int gatewayIdEncodingOffset()
    {
        return 0;
    }

    public static int gatewayIdEncodingLength()
    {
        return 32;
    }

    public static String gatewayIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte gatewayIdNullValue()
    {
        return (byte)0;
    }

    public static byte gatewayIdMinValue()
    {
        return (byte)32;
    }

    public static byte gatewayIdMaxValue()
    {
        return (byte)126;
    }

    public static int gatewayIdLength()
    {
        return 32;
    }


    public GatewayHealthEncoder gatewayId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String gatewayIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public GatewayHealthEncoder putGatewayId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 0, src, srcOffset, length);

        return this;
    }

    public GatewayHealthEncoder gatewayId(final String src)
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

    public GatewayHealthEncoder gatewayId(final CharSequence src)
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

    public static int stateId()
    {
        return 2;
    }

    public static int stateSinceVersion()
    {
        return 0;
    }

    public static int stateEncodingOffset()
    {
        return 32;
    }

    public static int stateEncodingLength()
    {
        return 1;
    }

    public static String stateMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public GatewayHealthEncoder state(final GatewayState value)
    {
        buffer.putByte(offset + 32, (byte)value.value());
        return this;
    }

    public static int lastTickAgeMsId()
    {
        return 3;
    }

    public static int lastTickAgeMsSinceVersion()
    {
        return 0;
    }

    public static int lastTickAgeMsEncodingOffset()
    {
        return 33;
    }

    public static int lastTickAgeMsEncodingLength()
    {
        return 4;
    }

    public static String lastTickAgeMsMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long lastTickAgeMsNullValue()
    {
        return 4294967295L;
    }

    public static long lastTickAgeMsMinValue()
    {
        return 0L;
    }

    public static long lastTickAgeMsMaxValue()
    {
        return 4294967294L;
    }

    public GatewayHealthEncoder lastTickAgeMs(final long value)
    {
        buffer.putInt(offset + 33, (int)value, BYTE_ORDER);
        return this;
    }


    public static int queueDepthId()
    {
        return 4;
    }

    public static int queueDepthSinceVersion()
    {
        return 0;
    }

    public static int queueDepthEncodingOffset()
    {
        return 37;
    }

    public static int queueDepthEncodingLength()
    {
        return 4;
    }

    public static String queueDepthMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long queueDepthNullValue()
    {
        return 4294967295L;
    }

    public static long queueDepthMinValue()
    {
        return 0L;
    }

    public static long queueDepthMaxValue()
    {
        return 4294967294L;
    }

    public GatewayHealthEncoder queueDepth(final long value)
    {
        buffer.putInt(offset + 37, (int)value, BYTE_ORDER);
        return this;
    }


    public static int messageId()
    {
        return 5;
    }

    public static int messageSinceVersion()
    {
        return 0;
    }

    public static int messageEncodingOffset()
    {
        return 41;
    }

    public static int messageEncodingLength()
    {
        return 128;
    }

    public static String messageMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte messageNullValue()
    {
        return (byte)0;
    }

    public static byte messageMinValue()
    {
        return (byte)32;
    }

    public static byte messageMaxValue()
    {
        return (byte)126;
    }

    public static int messageLength()
    {
        return 128;
    }


    public GatewayHealthEncoder message(final int index, final byte value)
    {
        if (index < 0 || index >= 128)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 41 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String messageCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public GatewayHealthEncoder putMessage(final byte[] src, final int srcOffset)
    {
        final int length = 128;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 41, src, srcOffset, length);

        return this;
    }

    public GatewayHealthEncoder message(final String src)
    {
        final int length = 128;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 41, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 41 + start, (byte)0);
        }

        return this;
    }

    public GatewayHealthEncoder message(final CharSequence src)
    {
        final int length = 128;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 41, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 41 + start, (byte)0);
        }

        return this;
    }

    public static int timestampId()
    {
        return 6;
    }

    public static int timestampSinceVersion()
    {
        return 0;
    }

    public static int timestampEncodingOffset()
    {
        return 169;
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

    public GatewayHealthEncoder timestamp(final long value)
    {
        buffer.putLong(offset + 169, value, BYTE_ORDER);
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

        final GatewayHealthDecoder decoder = new GatewayHealthDecoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
