/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.DirectBuffer;


/**
 * Gateway health and liveness
 */
@SuppressWarnings("all")
public final class GatewayHealthDecoder
{
    public static final int BLOCK_LENGTH = 161;
    public static final int TEMPLATE_ID = 8;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final GatewayHealthDecoder parentMessage = this;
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

    public GatewayHealthDecoder wrap(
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

    public GatewayHealthDecoder wrapAndApplyHeader(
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

    public GatewayHealthDecoder sbeRewind()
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
        return 16;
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
        return 16;
    }


    public byte gatewayId(final int index)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String gatewayIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getGatewayId(final byte[] dst, final int dstOffset)
    {
        final int length = 16;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 0, dst, dstOffset, length);

        return length;
    }

    public String gatewayId()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 0, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getGatewayId(final Appendable value)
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
        return 16;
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

    public short stateRaw()
    {
        return ((short)(buffer.getByte(offset + 16) & 0xFF));
    }

    public GatewayState state()
    {
        return GatewayState.get(((short)(buffer.getByte(offset + 16) & 0xFF)));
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
        return 17;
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

    public long lastTickAgeMs()
    {
        return (buffer.getInt(offset + 17, BYTE_ORDER) & 0xFFFF_FFFFL);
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
        return 21;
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

    public long queueDepth()
    {
        return (buffer.getInt(offset + 21, BYTE_ORDER) & 0xFFFF_FFFFL);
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
        return 25;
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


    public byte message(final int index)
    {
        if (index < 0 || index >= 128)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 25 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String messageCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getMessage(final byte[] dst, final int dstOffset)
    {
        final int length = 128;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 25, dst, dstOffset, length);

        return length;
    }

    public String message()
    {
        final byte[] dst = new byte[128];
        buffer.getBytes(offset + 25, dst, 0, 128);

        int end = 0;
        for (; end < 128 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getMessage(final Appendable value)
    {
        for (int i = 0; i < 128; ++i)
        {
            final int c = buffer.getByte(offset + 25 + i) & 0xFF;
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

        return 128;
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
        return 153;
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
        return buffer.getLong(offset + 153, BYTE_ORDER);
    }


    public String toString()
    {
        if (null == buffer)
        {
            return "";
        }

        final GatewayHealthDecoder decoder = new GatewayHealthDecoder();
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
        builder.append("[GatewayHealth](sbeTemplateId=");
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
        builder.append("gatewayId=");
        for (int i = 0; i < gatewayIdLength() && this.gatewayId(i) > 0; i++)
        {
            builder.append((char)this.gatewayId(i));
        }
        builder.append('|');
        builder.append("state=");
        builder.append(this.state());
        builder.append('|');
        builder.append("lastTickAgeMs=");
        builder.append(this.lastTickAgeMs());
        builder.append('|');
        builder.append("queueDepth=");
        builder.append(this.queueDepth());
        builder.append('|');
        builder.append("message=");
        for (int i = 0; i < messageLength() && this.message(i) > 0; i++)
        {
            builder.append((char)this.message(i));
        }
        builder.append('|');
        builder.append("timestamp=");
        builder.append(this.timestamp());

        limit(originalLimit);

        return builder;
    }
    
    public GatewayHealthDecoder sbeSkip()
    {
        sbeRewind();

        return this;
    }
}
