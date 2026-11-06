/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.DirectBuffer;


/**
 * Futures or options instrument
 */
@SuppressWarnings("all")
public final class InstrumentDecoder
{
    public static final int BLOCK_LENGTH = 118;
    public static final int TEMPLATE_ID = 1;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final InstrumentDecoder parentMessage = this;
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

    public InstrumentDecoder wrap(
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

    public InstrumentDecoder wrapAndApplyHeader(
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

    public InstrumentDecoder sbeRewind()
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

    public static int instrumentIdId()
    {
        return 1;
    }

    public static int instrumentIdSinceVersion()
    {
        return 0;
    }

    public static int instrumentIdEncodingOffset()
    {
        return 0;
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

        final int pos = offset + 0 + (index * 1);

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

        buffer.getBytes(offset + 0, dst, dstOffset, length);

        return length;
    }

    public String instrumentId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 0, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getInstrumentId(final Appendable value)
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


    public static int exchangeId()
    {
        return 2;
    }

    public static int exchangeSinceVersion()
    {
        return 0;
    }

    public static int exchangeEncodingOffset()
    {
        return 32;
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

        final int pos = offset + 32 + (index * 1);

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

        buffer.getBytes(offset + 32, dst, dstOffset, length);

        return length;
    }

    public String exchange()
    {
        final byte[] dst = new byte[8];
        buffer.getBytes(offset + 32, dst, 0, 8);

        int end = 0;
        for (; end < 8 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getExchange(final Appendable value)
    {
        for (int i = 0; i < 8; ++i)
        {
            final int c = buffer.getByte(offset + 32 + i) & 0xFF;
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


    public static int instrumentTypeId()
    {
        return 3;
    }

    public static int instrumentTypeSinceVersion()
    {
        return 0;
    }

    public static int instrumentTypeEncodingOffset()
    {
        return 40;
    }

    public static int instrumentTypeEncodingLength()
    {
        return 1;
    }

    public static String instrumentTypeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public short instrumentTypeRaw()
    {
        return ((short)(buffer.getByte(offset + 40) & 0xFF));
    }

    public InstrumentType instrumentType()
    {
        return InstrumentType.get(((short)(buffer.getByte(offset + 40) & 0xFF)));
    }


    public static int productId()
    {
        return 4;
    }

    public static int productSinceVersion()
    {
        return 0;
    }

    public static int productEncodingOffset()
    {
        return 41;
    }

    public static int productEncodingLength()
    {
        return 16;
    }

    public static String productMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte productNullValue()
    {
        return (byte)0;
    }

    public static byte productMinValue()
    {
        return (byte)32;
    }

    public static byte productMaxValue()
    {
        return (byte)126;
    }

    public static int productLength()
    {
        return 16;
    }


    public byte product(final int index)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 41 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String productCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getProduct(final byte[] dst, final int dstOffset)
    {
        final int length = 16;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 41, dst, dstOffset, length);

        return length;
    }

    public String product()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 41, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getProduct(final Appendable value)
    {
        for (int i = 0; i < 16; ++i)
        {
            final int c = buffer.getByte(offset + 41 + i) & 0xFF;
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


    public static int underlyingIdId()
    {
        return 5;
    }

    public static int underlyingIdSinceVersion()
    {
        return 0;
    }

    public static int underlyingIdEncodingOffset()
    {
        return 57;
    }

    public static int underlyingIdEncodingLength()
    {
        return 32;
    }

    public static String underlyingIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte underlyingIdNullValue()
    {
        return (byte)0;
    }

    public static byte underlyingIdMinValue()
    {
        return (byte)32;
    }

    public static byte underlyingIdMaxValue()
    {
        return (byte)126;
    }

    public static int underlyingIdLength()
    {
        return 32;
    }


    public byte underlyingId(final int index)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 57 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String underlyingIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getUnderlyingId(final byte[] dst, final int dstOffset)
    {
        final int length = 32;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 57, dst, dstOffset, length);

        return length;
    }

    public String underlyingId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 57, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getUnderlyingId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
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

        return 32;
    }


    public static int expiryId()
    {
        return 6;
    }

    public static int expirySinceVersion()
    {
        return 0;
    }

    public static int expiryEncodingOffset()
    {
        return 89;
    }

    public static int expiryEncodingLength()
    {
        return 4;
    }

    public static String expiryMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long expiryNullValue()
    {
        return 4294967295L;
    }

    public static long expiryMinValue()
    {
        return 0L;
    }

    public static long expiryMaxValue()
    {
        return 4294967294L;
    }

    public long expiry()
    {
        return (buffer.getInt(offset + 89, BYTE_ORDER) & 0xFFFF_FFFFL);
    }


    public static int strikeId()
    {
        return 7;
    }

    public static int strikeSinceVersion()
    {
        return 0;
    }

    public static int strikeEncodingOffset()
    {
        return 93;
    }

    public static int strikeEncodingLength()
    {
        return 8;
    }

    public static String strikeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double strikeNullValue()
    {
        return Double.NaN;
    }

    public static double strikeMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double strikeMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double strike()
    {
        return buffer.getDouble(offset + 93, BYTE_ORDER);
    }


    public static int callPutId()
    {
        return 8;
    }

    public static int callPutSinceVersion()
    {
        return 0;
    }

    public static int callPutEncodingOffset()
    {
        return 101;
    }

    public static int callPutEncodingLength()
    {
        return 1;
    }

    public static String callPutMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public byte callPutRaw()
    {
        return buffer.getByte(offset + 101);
    }

    public CallPut callPut()
    {
        return CallPut.get(buffer.getByte(offset + 101));
    }


    public static int multiplierId()
    {
        return 9;
    }

    public static int multiplierSinceVersion()
    {
        return 0;
    }

    public static int multiplierEncodingOffset()
    {
        return 102;
    }

    public static int multiplierEncodingLength()
    {
        return 4;
    }

    public static String multiplierMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int multiplierNullValue()
    {
        return -2147483648;
    }

    public static int multiplierMinValue()
    {
        return -2147483647;
    }

    public static int multiplierMaxValue()
    {
        return 2147483647;
    }

    public int multiplier()
    {
        return buffer.getInt(offset + 102, BYTE_ORDER);
    }


    public static int tickSizeId()
    {
        return 10;
    }

    public static int tickSizeSinceVersion()
    {
        return 0;
    }

    public static int tickSizeEncodingOffset()
    {
        return 106;
    }

    public static int tickSizeEncodingLength()
    {
        return 8;
    }

    public static String tickSizeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double tickSizeNullValue()
    {
        return Double.NaN;
    }

    public static double tickSizeMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double tickSizeMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double tickSize()
    {
        return buffer.getDouble(offset + 106, BYTE_ORDER);
    }


    public static int lotSizeId()
    {
        return 11;
    }

    public static int lotSizeSinceVersion()
    {
        return 0;
    }

    public static int lotSizeEncodingOffset()
    {
        return 114;
    }

    public static int lotSizeEncodingLength()
    {
        return 4;
    }

    public static String lotSizeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int lotSizeNullValue()
    {
        return -2147483648;
    }

    public static int lotSizeMinValue()
    {
        return -2147483647;
    }

    public static int lotSizeMaxValue()
    {
        return 2147483647;
    }

    public int lotSize()
    {
        return buffer.getInt(offset + 114, BYTE_ORDER);
    }


    public String toString()
    {
        if (null == buffer)
        {
            return "";
        }

        final InstrumentDecoder decoder = new InstrumentDecoder();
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
        builder.append("[Instrument](sbeTemplateId=");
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
        builder.append("instrumentId=");
        for (int i = 0; i < instrumentIdLength() && this.instrumentId(i) > 0; i++)
        {
            builder.append((char)this.instrumentId(i));
        }
        builder.append('|');
        builder.append("exchange=");
        for (int i = 0; i < exchangeLength() && this.exchange(i) > 0; i++)
        {
            builder.append((char)this.exchange(i));
        }
        builder.append('|');
        builder.append("instrumentType=");
        builder.append(this.instrumentType());
        builder.append('|');
        builder.append("product=");
        for (int i = 0; i < productLength() && this.product(i) > 0; i++)
        {
            builder.append((char)this.product(i));
        }
        builder.append('|');
        builder.append("underlyingId=");
        for (int i = 0; i < underlyingIdLength() && this.underlyingId(i) > 0; i++)
        {
            builder.append((char)this.underlyingId(i));
        }
        builder.append('|');
        builder.append("expiry=");
        builder.append(this.expiry());
        builder.append('|');
        builder.append("strike=");
        builder.append(this.strike());
        builder.append('|');
        builder.append("callPut=");
        builder.append(this.callPut());
        builder.append('|');
        builder.append("multiplier=");
        builder.append(this.multiplier());
        builder.append('|');
        builder.append("tickSize=");
        builder.append(this.tickSize());
        builder.append('|');
        builder.append("lotSize=");
        builder.append(this.lotSize());

        limit(originalLimit);

        return builder;
    }
    
    public InstrumentDecoder sbeSkip()
    {
        sbeRewind();

        return this;
    }
}
