/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.DirectBuffer;


/**
 * One chain's quote centre and band calibration, once a minute (docs/architecture/33 §4.2)
 */
@SuppressWarnings("all")
public final class CentreFrameDecoder
{
    public static final int BLOCK_LENGTH = 357;
    public static final int TEMPLATE_ID = 30;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final CentreFrameDecoder parentMessage = this;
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

    public CentreFrameDecoder wrap(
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

    public CentreFrameDecoder wrapAndApplyHeader(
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

    public CentreFrameDecoder sbeRewind()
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

    public static int chainIdId()
    {
        return 1;
    }

    public static int chainIdSinceVersion()
    {
        return 0;
    }

    public static int chainIdEncodingOffset()
    {
        return 0;
    }

    public static int chainIdEncodingLength()
    {
        return 32;
    }

    public static String chainIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte chainIdNullValue()
    {
        return (byte)0;
    }

    public static byte chainIdMinValue()
    {
        return (byte)32;
    }

    public static byte chainIdMaxValue()
    {
        return (byte)126;
    }

    public static int chainIdLength()
    {
        return 32;
    }


    public byte chainId(final int index)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String chainIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getChainId(final byte[] dst, final int dstOffset)
    {
        final int length = 32;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 0, dst, dstOffset, length);

        return length;
    }

    public String chainId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 0, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getChainId(final Appendable value)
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


    public static int productId()
    {
        return 2;
    }

    public static int productSinceVersion()
    {
        return 0;
    }

    public static int productEncodingOffset()
    {
        return 32;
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

        final int pos = offset + 32 + (index * 1);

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

        buffer.getBytes(offset + 32, dst, dstOffset, length);

        return length;
    }

    public String product()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 32, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getProduct(final Appendable value)
    {
        for (int i = 0; i < 16; ++i)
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

        return 16;
    }


    public static int schemeId()
    {
        return 3;
    }

    public static int schemeSinceVersion()
    {
        return 0;
    }

    public static int schemeEncodingOffset()
    {
        return 48;
    }

    public static int schemeEncodingLength()
    {
        return 64;
    }

    public static String schemeMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte schemeNullValue()
    {
        return (byte)0;
    }

    public static byte schemeMinValue()
    {
        return (byte)32;
    }

    public static byte schemeMaxValue()
    {
        return (byte)126;
    }

    public static int schemeLength()
    {
        return 64;
    }


    public byte scheme(final int index)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 48 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String schemeCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getScheme(final byte[] dst, final int dstOffset)
    {
        final int length = 64;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 48, dst, dstOffset, length);

        return length;
    }

    public String scheme()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 48, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getScheme(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 48 + i) & 0xFF;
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


    public static int statusId()
    {
        return 4;
    }

    public static int statusSinceVersion()
    {
        return 0;
    }

    public static int statusEncodingOffset()
    {
        return 112;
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
        return ((short)(buffer.getByte(offset + 112) & 0xFF));
    }

    public CentreStatus status()
    {
        return CentreStatus.get(((short)(buffer.getByte(offset + 112) & 0xFF)));
    }


    public static int seqId()
    {
        return 5;
    }

    public static int seqSinceVersion()
    {
        return 0;
    }

    public static int seqEncodingOffset()
    {
        return 113;
    }

    public static int seqEncodingLength()
    {
        return 8;
    }

    public static String seqMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long seqNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long seqMinValue()
    {
        return 0x0L;
    }

    public static long seqMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long seq()
    {
        return buffer.getLong(offset + 113, BYTE_ORDER);
    }


    public static int publishedAtId()
    {
        return 6;
    }

    public static int publishedAtSinceVersion()
    {
        return 0;
    }

    public static int publishedAtEncodingOffset()
    {
        return 121;
    }

    public static int publishedAtEncodingLength()
    {
        return 8;
    }

    public static String publishedAtMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long publishedAtNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long publishedAtMinValue()
    {
        return 0x0L;
    }

    public static long publishedAtMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long publishedAt()
    {
        return buffer.getLong(offset + 121, BYTE_ORDER);
    }


    public static int atMsId()
    {
        return 7;
    }

    public static int atMsSinceVersion()
    {
        return 0;
    }

    public static int atMsEncodingOffset()
    {
        return 129;
    }

    public static int atMsEncodingLength()
    {
        return 8;
    }

    public static String atMsMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long atMsNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long atMsMinValue()
    {
        return 0x0L;
    }

    public static long atMsMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long atMs()
    {
        return buffer.getLong(offset + 129, BYTE_ORDER);
    }


    public static int tradingDayId()
    {
        return 8;
    }

    public static int tradingDaySinceVersion()
    {
        return 0;
    }

    public static int tradingDayEncodingOffset()
    {
        return 137;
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

        final int pos = offset + 137 + (index * 1);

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

        buffer.getBytes(offset + 137, dst, dstOffset, length);

        return length;
    }

    public String tradingDay()
    {
        final byte[] dst = new byte[8];
        buffer.getBytes(offset + 137, dst, 0, 8);

        int end = 0;
        for (; end < 8 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getTradingDay(final Appendable value)
    {
        for (int i = 0; i < 8; ++i)
        {
            final int c = buffer.getByte(offset + 137 + i) & 0xFF;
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


    public static int seedDayId()
    {
        return 9;
    }

    public static int seedDaySinceVersion()
    {
        return 0;
    }

    public static int seedDayEncodingOffset()
    {
        return 145;
    }

    public static int seedDayEncodingLength()
    {
        return 8;
    }

    public static String seedDayMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte seedDayNullValue()
    {
        return (byte)0;
    }

    public static byte seedDayMinValue()
    {
        return (byte)32;
    }

    public static byte seedDayMaxValue()
    {
        return (byte)126;
    }

    public static int seedDayLength()
    {
        return 8;
    }


    public byte seedDay(final int index)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 145 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String seedDayCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getSeedDay(final byte[] dst, final int dstOffset)
    {
        final int length = 8;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 145, dst, dstOffset, length);

        return length;
    }

    public String seedDay()
    {
        final byte[] dst = new byte[8];
        buffer.getBytes(offset + 145, dst, 0, 8);

        int end = 0;
        for (; end < 8 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getSeedDay(final Appendable value)
    {
        for (int i = 0; i < 8; ++i)
        {
            final int c = buffer.getByte(offset + 145 + i) & 0xFF;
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


    public static int adjustRevisionId()
    {
        return 10;
    }

    public static int adjustRevisionSinceVersion()
    {
        return 0;
    }

    public static int adjustRevisionEncodingOffset()
    {
        return 153;
    }

    public static int adjustRevisionEncodingLength()
    {
        return 8;
    }

    public static String adjustRevisionMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long adjustRevisionNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long adjustRevisionMinValue()
    {
        return 0x0L;
    }

    public static long adjustRevisionMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public long adjustRevision()
    {
        return buffer.getLong(offset + 153, BYTE_ORDER);
    }


    public static int forwardId()
    {
        return 11;
    }

    public static int forwardSinceVersion()
    {
        return 0;
    }

    public static int forwardEncodingOffset()
    {
        return 161;
    }

    public static int forwardEncodingLength()
    {
        return 8;
    }

    public static String forwardMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double forwardNullValue()
    {
        return Double.NaN;
    }

    public static double forwardMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double forwardMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double forward()
    {
        return buffer.getDouble(offset + 161, BYTE_ORDER);
    }


    public static int tauId()
    {
        return 12;
    }

    public static int tauSinceVersion()
    {
        return 0;
    }

    public static int tauEncodingOffset()
    {
        return 169;
    }

    public static int tauEncodingLength()
    {
        return 8;
    }

    public static String tauMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double tauNullValue()
    {
        return Double.NaN;
    }

    public static double tauMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double tauMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double tau()
    {
        return buffer.getDouble(offset + 169, BYTE_ORDER);
    }


    public static int recordsId()
    {
        return 13;
    }

    public static int recordsSinceVersion()
    {
        return 0;
    }

    public static int recordsEncodingOffset()
    {
        return 177;
    }

    public static int recordsEncodingLength()
    {
        return 4;
    }

    public static String recordsMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static int recordsNullValue()
    {
        return -2147483648;
    }

    public static int recordsMinValue()
    {
        return -2147483647;
    }

    public static int recordsMaxValue()
    {
        return 2147483647;
    }

    public int records()
    {
        return buffer.getInt(offset + 177, BYTE_ORDER);
    }


    public static int zId()
    {
        return 14;
    }

    public static int zSinceVersion()
    {
        return 0;
    }

    public static int zEncodingOffset()
    {
        return 181;
    }

    public static int zEncodingLength()
    {
        return 8;
    }

    public static String zMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double zNullValue()
    {
        return Double.NaN;
    }

    public static double zMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double zMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double z()
    {
        return buffer.getDouble(offset + 181, BYTE_ORDER);
    }


    public static int halfLifeSId()
    {
        return 15;
    }

    public static int halfLifeSSinceVersion()
    {
        return 0;
    }

    public static int halfLifeSEncodingOffset()
    {
        return 189;
    }

    public static int halfLifeSEncodingLength()
    {
        return 8;
    }

    public static String halfLifeSMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double halfLifeSNullValue()
    {
        return Double.NaN;
    }

    public static double halfLifeSMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double halfLifeSMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double halfLifeS()
    {
        return buffer.getDouble(offset + 189, BYTE_ORDER);
    }


    public static int floorLagId()
    {
        return 16;
    }

    public static int floorLagSinceVersion()
    {
        return 0;
    }

    public static int floorLagEncodingOffset()
    {
        return 197;
    }

    public static int floorLagEncodingLength()
    {
        return 8;
    }

    public static String floorLagMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double floorLagNullValue()
    {
        return Double.NaN;
    }

    public static double floorLagMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double floorLagMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double floorLag()
    {
        return buffer.getDouble(offset + 197, BYTE_ORDER);
    }


    public static int floorLooId()
    {
        return 17;
    }

    public static int floorLooSinceVersion()
    {
        return 0;
    }

    public static int floorLooEncodingOffset()
    {
        return 205;
    }

    public static int floorLooEncodingLength()
    {
        return 8;
    }

    public static String floorLooMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double floorLooNullValue()
    {
        return Double.NaN;
    }

    public static double floorLooMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double floorLooMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double floorLoo()
    {
        return buffer.getDouble(offset + 205, BYTE_ORDER);
    }


    public static int spreadRefId()
    {
        return 18;
    }

    public static int spreadRefSinceVersion()
    {
        return 0;
    }

    public static int spreadRefEncodingOffset()
    {
        return 213;
    }

    public static int spreadRefEncodingLength()
    {
        return 8;
    }

    public static String spreadRefMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double spreadRefNullValue()
    {
        return Double.NaN;
    }

    public static double spreadRefMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double spreadRefMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double spreadRef()
    {
        return buffer.getDouble(offset + 213, BYTE_ORDER);
    }


    public static int optionTickId()
    {
        return 19;
    }

    public static int optionTickSinceVersion()
    {
        return 0;
    }

    public static int optionTickEncodingOffset()
    {
        return 221;
    }

    public static int optionTickEncodingLength()
    {
        return 8;
    }

    public static String optionTickMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static double optionTickNullValue()
    {
        return Double.NaN;
    }

    public static double optionTickMinValue()
    {
        return -1.7976931348623157E308d;
    }

    public static double optionTickMaxValue()
    {
        return 1.7976931348623157E308d;
    }

    public double optionTick()
    {
        return buffer.getDouble(offset + 221, BYTE_ORDER);
    }


    public static int errorId()
    {
        return 20;
    }

    public static int errorSinceVersion()
    {
        return 0;
    }

    public static int errorEncodingOffset()
    {
        return 229;
    }

    public static int errorEncodingLength()
    {
        return 128;
    }

    public static String errorMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte errorNullValue()
    {
        return (byte)0;
    }

    public static byte errorMinValue()
    {
        return (byte)32;
    }

    public static byte errorMaxValue()
    {
        return (byte)126;
    }

    public static int errorLength()
    {
        return 128;
    }


    public byte error(final int index)
    {
        if (index < 0 || index >= 128)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 229 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String errorCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getError(final byte[] dst, final int dstOffset)
    {
        final int length = 128;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 229, dst, dstOffset, length);

        return length;
    }

    public String error()
    {
        final byte[] dst = new byte[128];
        buffer.getBytes(offset + 229, dst, 0, 128);

        int end = 0;
        for (; end < 128 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getError(final Appendable value)
    {
        for (int i = 0; i < 128; ++i)
        {
            final int c = buffer.getByte(offset + 229 + i) & 0xFF;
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


    private final CenterDecoder center = new CenterDecoder(this);

    public static long centerDecoderId()
    {
        return 30;
    }

    public static int centerDecoderSinceVersion()
    {
        return 0;
    }

    /**
     * fitted centre on SurfaceCenter.KGRID
     *
     * @return CenterDecoder : fitted centre on SurfaceCenter.KGRID
     */
    public CenterDecoder center()
    {
        center.wrap(buffer);
        return center;
    }

    /**
     * fitted centre on SurfaceCenter.KGRID
     */

    public static final class CenterDecoder
        implements Iterable<CenterDecoder>, java.util.Iterator<CenterDecoder>
    {
        public static final int HEADER_SIZE = 4;
        private final CentreFrameDecoder parentMessage;
        private DirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int blockLength;

        CenterDecoder(final CentreFrameDecoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final DirectBuffer buffer)
        {
            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            final int limit = parentMessage.limit();
            parentMessage.limit(limit + HEADER_SIZE);
            blockLength = (buffer.getShort(limit + 0, BYTE_ORDER) & 0xFFFF);
            count = (buffer.getShort(limit + 2, BYTE_ORDER) & 0xFFFF);
        }

        public CenterDecoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + blockLength);
            ++index;

            return this;
        }

        public static int countMinValue()
        {
            return 0;
        }

        public static int countMaxValue()
        {
            return 65534;
        }

        public static int sbeHeaderSize()
        {
            return HEADER_SIZE;
        }

        public static int sbeBlockLength()
        {
            return 8;
        }

        public int actingBlockLength()
        {
            return blockLength;
        }

        public int actingVersion()
        {
            return parentMessage.actingVersion;
        }

        public int count()
        {
            return count;
        }

        public java.util.Iterator<CenterDecoder> iterator()
        {
            return this;
        }

        public void remove()
        {
            throw new UnsupportedOperationException();
        }

        public boolean hasNext()
        {
            return index < count;
        }

        public static int valueId()
        {
            return 31;
        }

        public static int valueSinceVersion()
        {
            return 0;
        }

        public static int valueEncodingOffset()
        {
            return 0;
        }

        public static int valueEncodingLength()
        {
            return 8;
        }

        public static String valueMetaAttribute(final MetaAttribute metaAttribute)
        {
            if (MetaAttribute.PRESENCE == metaAttribute)
            {
                return "required";
            }

            return "";
        }

        public static double valueNullValue()
        {
            return Double.NaN;
        }

        public static double valueMinValue()
        {
            return -1.7976931348623157E308d;
        }

        public static double valueMaxValue()
        {
            return 1.7976931348623157E308d;
        }

        public double value()
        {
            return buffer.getDouble(offset + 0, BYTE_ORDER);
        }


        public StringBuilder appendTo(final StringBuilder builder)
        {
            if (null == buffer)
            {
                return builder;
            }

            builder.append('(');
            builder.append("value=");
            builder.append(this.value());
            builder.append(')');

            return builder;
        }
        
        public CenterDecoder sbeSkip()
        {

            return this;
        }
    }

    private final AdjustDecoder adjust = new AdjustDecoder(this);

    public static long adjustDecoderId()
    {
        return 40;
    }

    public static int adjustDecoderSinceVersion()
    {
        return 0;
    }

    /**
     * manual offsets by strike, ascending, linear in ln K between them (33 §5); centre at K = center(ln K/F) + offset(K)
     *
     * @return AdjustDecoder : manual offsets by strike, ascending, linear in ln K between them (33 §5); centre at K = center(ln K/F) + offset(K)
     */
    public AdjustDecoder adjust()
    {
        adjust.wrap(buffer);
        return adjust;
    }

    /**
     * manual offsets by strike, ascending, linear in ln K between them (33 §5); centre at K = center(ln K/F) + offset(K)
     */

    public static final class AdjustDecoder
        implements Iterable<AdjustDecoder>, java.util.Iterator<AdjustDecoder>
    {
        public static final int HEADER_SIZE = 4;
        private final CentreFrameDecoder parentMessage;
        private DirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int blockLength;

        AdjustDecoder(final CentreFrameDecoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final DirectBuffer buffer)
        {
            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            final int limit = parentMessage.limit();
            parentMessage.limit(limit + HEADER_SIZE);
            blockLength = (buffer.getShort(limit + 0, BYTE_ORDER) & 0xFFFF);
            count = (buffer.getShort(limit + 2, BYTE_ORDER) & 0xFFFF);
        }

        public AdjustDecoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + blockLength);
            ++index;

            return this;
        }

        public static int countMinValue()
        {
            return 0;
        }

        public static int countMaxValue()
        {
            return 65534;
        }

        public static int sbeHeaderSize()
        {
            return HEADER_SIZE;
        }

        public static int sbeBlockLength()
        {
            return 16;
        }

        public int actingBlockLength()
        {
            return blockLength;
        }

        public int actingVersion()
        {
            return parentMessage.actingVersion;
        }

        public int count()
        {
            return count;
        }

        public java.util.Iterator<AdjustDecoder> iterator()
        {
            return this;
        }

        public void remove()
        {
            throw new UnsupportedOperationException();
        }

        public boolean hasNext()
        {
            return index < count;
        }

        public static int strikeId()
        {
            return 41;
        }

        public static int strikeSinceVersion()
        {
            return 0;
        }

        public static int strikeEncodingOffset()
        {
            return 0;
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
            return buffer.getDouble(offset + 0, BYTE_ORDER);
        }


        public static int offsetId()
        {
            return 42;
        }

        public static int offsetSinceVersion()
        {
            return 0;
        }

        public static int offsetEncodingOffset()
        {
            return 8;
        }

        public static int offsetEncodingLength()
        {
            return 8;
        }

        public static String offsetMetaAttribute(final MetaAttribute metaAttribute)
        {
            if (MetaAttribute.PRESENCE == metaAttribute)
            {
                return "required";
            }

            return "";
        }

        public static double offsetNullValue()
        {
            return Double.NaN;
        }

        public static double offsetMinValue()
        {
            return -1.7976931348623157E308d;
        }

        public static double offsetMaxValue()
        {
            return 1.7976931348623157E308d;
        }

        public double offset()
        {
            return buffer.getDouble(offset + 8, BYTE_ORDER);
        }


        public StringBuilder appendTo(final StringBuilder builder)
        {
            if (null == buffer)
            {
                return builder;
            }

            builder.append('(');
            builder.append("strike=");
            builder.append(this.strike());
            builder.append('|');
            builder.append("offset=");
            builder.append(this.offset());
            builder.append(')');

            return builder;
        }
        
        public AdjustDecoder sbeSkip()
        {

            return this;
        }
    }

    private final SLagDecoder sLag = new SLagDecoder(this);

    public static long sLagDecoderId()
    {
        return 50;
    }

    public static int sLagDecoderSinceVersion()
    {
        return 0;
    }

    public SLagDecoder sLag()
    {
        sLag.wrap(buffer);
        return sLag;
    }

    public static final class SLagDecoder
        implements Iterable<SLagDecoder>, java.util.Iterator<SLagDecoder>
    {
        public static final int HEADER_SIZE = 4;
        private final CentreFrameDecoder parentMessage;
        private DirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int blockLength;

        SLagDecoder(final CentreFrameDecoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final DirectBuffer buffer)
        {
            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            final int limit = parentMessage.limit();
            parentMessage.limit(limit + HEADER_SIZE);
            blockLength = (buffer.getShort(limit + 0, BYTE_ORDER) & 0xFFFF);
            count = (buffer.getShort(limit + 2, BYTE_ORDER) & 0xFFFF);
        }

        public SLagDecoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + blockLength);
            ++index;

            return this;
        }

        public static int countMinValue()
        {
            return 0;
        }

        public static int countMaxValue()
        {
            return 65534;
        }

        public static int sbeHeaderSize()
        {
            return HEADER_SIZE;
        }

        public static int sbeBlockLength()
        {
            return 8;
        }

        public int actingBlockLength()
        {
            return blockLength;
        }

        public int actingVersion()
        {
            return parentMessage.actingVersion;
        }

        public int count()
        {
            return count;
        }

        public java.util.Iterator<SLagDecoder> iterator()
        {
            return this;
        }

        public void remove()
        {
            throw new UnsupportedOperationException();
        }

        public boolean hasNext()
        {
            return index < count;
        }

        public static int valueId()
        {
            return 51;
        }

        public static int valueSinceVersion()
        {
            return 0;
        }

        public static int valueEncodingOffset()
        {
            return 0;
        }

        public static int valueEncodingLength()
        {
            return 8;
        }

        public static String valueMetaAttribute(final MetaAttribute metaAttribute)
        {
            if (MetaAttribute.PRESENCE == metaAttribute)
            {
                return "required";
            }

            return "";
        }

        public static double valueNullValue()
        {
            return Double.NaN;
        }

        public static double valueMinValue()
        {
            return -1.7976931348623157E308d;
        }

        public static double valueMaxValue()
        {
            return 1.7976931348623157E308d;
        }

        public double value()
        {
            return buffer.getDouble(offset + 0, BYTE_ORDER);
        }


        public StringBuilder appendTo(final StringBuilder builder)
        {
            if (null == buffer)
            {
                return builder;
            }

            builder.append('(');
            builder.append("value=");
            builder.append(this.value());
            builder.append(')');

            return builder;
        }
        
        public SLagDecoder sbeSkip()
        {

            return this;
        }
    }

    private final SLooDecoder sLoo = new SLooDecoder(this);

    public static long sLooDecoderId()
    {
        return 60;
    }

    public static int sLooDecoderSinceVersion()
    {
        return 0;
    }

    public SLooDecoder sLoo()
    {
        sLoo.wrap(buffer);
        return sLoo;
    }

    public static final class SLooDecoder
        implements Iterable<SLooDecoder>, java.util.Iterator<SLooDecoder>
    {
        public static final int HEADER_SIZE = 4;
        private final CentreFrameDecoder parentMessage;
        private DirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int blockLength;

        SLooDecoder(final CentreFrameDecoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final DirectBuffer buffer)
        {
            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            final int limit = parentMessage.limit();
            parentMessage.limit(limit + HEADER_SIZE);
            blockLength = (buffer.getShort(limit + 0, BYTE_ORDER) & 0xFFFF);
            count = (buffer.getShort(limit + 2, BYTE_ORDER) & 0xFFFF);
        }

        public SLooDecoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + blockLength);
            ++index;

            return this;
        }

        public static int countMinValue()
        {
            return 0;
        }

        public static int countMaxValue()
        {
            return 65534;
        }

        public static int sbeHeaderSize()
        {
            return HEADER_SIZE;
        }

        public static int sbeBlockLength()
        {
            return 8;
        }

        public int actingBlockLength()
        {
            return blockLength;
        }

        public int actingVersion()
        {
            return parentMessage.actingVersion;
        }

        public int count()
        {
            return count;
        }

        public java.util.Iterator<SLooDecoder> iterator()
        {
            return this;
        }

        public void remove()
        {
            throw new UnsupportedOperationException();
        }

        public boolean hasNext()
        {
            return index < count;
        }

        public static int valueId()
        {
            return 61;
        }

        public static int valueSinceVersion()
        {
            return 0;
        }

        public static int valueEncodingOffset()
        {
            return 0;
        }

        public static int valueEncodingLength()
        {
            return 8;
        }

        public static String valueMetaAttribute(final MetaAttribute metaAttribute)
        {
            if (MetaAttribute.PRESENCE == metaAttribute)
            {
                return "required";
            }

            return "";
        }

        public static double valueNullValue()
        {
            return Double.NaN;
        }

        public static double valueMinValue()
        {
            return -1.7976931348623157E308d;
        }

        public static double valueMaxValue()
        {
            return 1.7976931348623157E308d;
        }

        public double value()
        {
            return buffer.getDouble(offset + 0, BYTE_ORDER);
        }


        public StringBuilder appendTo(final StringBuilder builder)
        {
            if (null == buffer)
            {
                return builder;
            }

            builder.append('(');
            builder.append("value=");
            builder.append(this.value());
            builder.append(')');

            return builder;
        }
        
        public SLooDecoder sbeSkip()
        {

            return this;
        }
    }

    public String toString()
    {
        if (null == buffer)
        {
            return "";
        }

        final CentreFrameDecoder decoder = new CentreFrameDecoder();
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
        builder.append("[CentreFrame](sbeTemplateId=");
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
        builder.append("chainId=");
        for (int i = 0; i < chainIdLength() && this.chainId(i) > 0; i++)
        {
            builder.append((char)this.chainId(i));
        }
        builder.append('|');
        builder.append("product=");
        for (int i = 0; i < productLength() && this.product(i) > 0; i++)
        {
            builder.append((char)this.product(i));
        }
        builder.append('|');
        builder.append("scheme=");
        for (int i = 0; i < schemeLength() && this.scheme(i) > 0; i++)
        {
            builder.append((char)this.scheme(i));
        }
        builder.append('|');
        builder.append("status=");
        builder.append(this.status());
        builder.append('|');
        builder.append("seq=");
        builder.append(this.seq());
        builder.append('|');
        builder.append("publishedAt=");
        builder.append(this.publishedAt());
        builder.append('|');
        builder.append("atMs=");
        builder.append(this.atMs());
        builder.append('|');
        builder.append("tradingDay=");
        for (int i = 0; i < tradingDayLength() && this.tradingDay(i) > 0; i++)
        {
            builder.append((char)this.tradingDay(i));
        }
        builder.append('|');
        builder.append("seedDay=");
        for (int i = 0; i < seedDayLength() && this.seedDay(i) > 0; i++)
        {
            builder.append((char)this.seedDay(i));
        }
        builder.append('|');
        builder.append("adjustRevision=");
        builder.append(this.adjustRevision());
        builder.append('|');
        builder.append("forward=");
        builder.append(this.forward());
        builder.append('|');
        builder.append("tau=");
        builder.append(this.tau());
        builder.append('|');
        builder.append("records=");
        builder.append(this.records());
        builder.append('|');
        builder.append("z=");
        builder.append(this.z());
        builder.append('|');
        builder.append("halfLifeS=");
        builder.append(this.halfLifeS());
        builder.append('|');
        builder.append("floorLag=");
        builder.append(this.floorLag());
        builder.append('|');
        builder.append("floorLoo=");
        builder.append(this.floorLoo());
        builder.append('|');
        builder.append("spreadRef=");
        builder.append(this.spreadRef());
        builder.append('|');
        builder.append("optionTick=");
        builder.append(this.optionTick());
        builder.append('|');
        builder.append("error=");
        for (int i = 0; i < errorLength() && this.error(i) > 0; i++)
        {
            builder.append((char)this.error(i));
        }
        builder.append('|');
        builder.append("center=[");
        final int centerOriginalOffset = center.offset;
        final int centerOriginalIndex = center.index;
        final CenterDecoder center = this.center();
        if (center.count() > 0)
        {
            while (center.hasNext())
            {
                center.next().appendTo(builder);
                builder.append(',');
            }
            builder.setLength(builder.length() - 1);
        }
        center.offset = centerOriginalOffset;
        center.index = centerOriginalIndex;
        builder.append(']');
        builder.append('|');
        builder.append("adjust=[");
        final int adjustOriginalOffset = adjust.offset;
        final int adjustOriginalIndex = adjust.index;
        final AdjustDecoder adjust = this.adjust();
        if (adjust.count() > 0)
        {
            while (adjust.hasNext())
            {
                adjust.next().appendTo(builder);
                builder.append(',');
            }
            builder.setLength(builder.length() - 1);
        }
        adjust.offset = adjustOriginalOffset;
        adjust.index = adjustOriginalIndex;
        builder.append(']');
        builder.append('|');
        builder.append("sLag=[");
        final int sLagOriginalOffset = sLag.offset;
        final int sLagOriginalIndex = sLag.index;
        final SLagDecoder sLag = this.sLag();
        if (sLag.count() > 0)
        {
            while (sLag.hasNext())
            {
                sLag.next().appendTo(builder);
                builder.append(',');
            }
            builder.setLength(builder.length() - 1);
        }
        sLag.offset = sLagOriginalOffset;
        sLag.index = sLagOriginalIndex;
        builder.append(']');
        builder.append('|');
        builder.append("sLoo=[");
        final int sLooOriginalOffset = sLoo.offset;
        final int sLooOriginalIndex = sLoo.index;
        final SLooDecoder sLoo = this.sLoo();
        if (sLoo.count() > 0)
        {
            while (sLoo.hasNext())
            {
                sLoo.next().appendTo(builder);
                builder.append(',');
            }
            builder.setLength(builder.length() - 1);
        }
        sLoo.offset = sLooOriginalOffset;
        sLoo.index = sLooOriginalIndex;
        builder.append(']');

        limit(originalLimit);

        return builder;
    }
    
    public CentreFrameDecoder sbeSkip()
    {
        sbeRewind();
        CenterDecoder center = this.center();
        if (center.count() > 0)
        {
            while (center.hasNext())
            {
                center.next();
                center.sbeSkip();
            }
        }
        AdjustDecoder adjust = this.adjust();
        if (adjust.count() > 0)
        {
            while (adjust.hasNext())
            {
                adjust.next();
                adjust.sbeSkip();
            }
        }
        SLagDecoder sLag = this.sLag();
        if (sLag.count() > 0)
        {
            while (sLag.hasNext())
            {
                sLag.next();
                sLag.sbeSkip();
            }
        }
        SLooDecoder sLoo = this.sLoo();
        if (sLoo.count() > 0)
        {
            while (sLoo.hasNext())
            {
                sLoo.next();
                sLoo.sbeSkip();
            }
        }

        return this;
    }
}
