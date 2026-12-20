/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * One chain's quote centre and band calibration, once a minute (docs/architecture/33 §4.2)
 */
@SuppressWarnings("all")
public final class CentreFrameEncoder
{
    public static final int BLOCK_LENGTH = 357;
    public static final int TEMPLATE_ID = 30;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final CentreFrameEncoder parentMessage = this;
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

    public CentreFrameEncoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public CentreFrameEncoder wrapAndApplyHeader(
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


    public CentreFrameEncoder chainId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String chainIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public CentreFrameEncoder putChainId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 0, src, srcOffset, length);

        return this;
    }

    public CentreFrameEncoder chainId(final String src)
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

    public CentreFrameEncoder chainId(final CharSequence src)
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


    public CentreFrameEncoder product(final int index, final byte value)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 32 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String productCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public CentreFrameEncoder putProduct(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 32, src, srcOffset, length);

        return this;
    }

    public CentreFrameEncoder product(final String src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 32, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 32 + start, (byte)0);
        }

        return this;
    }

    public CentreFrameEncoder product(final CharSequence src)
    {
        final int length = 16;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 32, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 32 + start, (byte)0);
        }

        return this;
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


    public CentreFrameEncoder scheme(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 48 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String schemeCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public CentreFrameEncoder putScheme(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 48, src, srcOffset, length);

        return this;
    }

    public CentreFrameEncoder scheme(final String src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 48, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 48 + start, (byte)0);
        }

        return this;
    }

    public CentreFrameEncoder scheme(final CharSequence src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 48, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 48 + start, (byte)0);
        }

        return this;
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

    public CentreFrameEncoder status(final CentreStatus value)
    {
        buffer.putByte(offset + 112, (byte)value.value());
        return this;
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

    public CentreFrameEncoder seq(final long value)
    {
        buffer.putLong(offset + 113, value, BYTE_ORDER);
        return this;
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

    public CentreFrameEncoder publishedAt(final long value)
    {
        buffer.putLong(offset + 121, value, BYTE_ORDER);
        return this;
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

    public CentreFrameEncoder atMs(final long value)
    {
        buffer.putLong(offset + 129, value, BYTE_ORDER);
        return this;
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


    public CentreFrameEncoder tradingDay(final int index, final byte value)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 137 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String tradingDayCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public CentreFrameEncoder putTradingDay(final byte[] src, final int srcOffset)
    {
        final int length = 8;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 137, src, srcOffset, length);

        return this;
    }

    public CentreFrameEncoder tradingDay(final String src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 137, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 137 + start, (byte)0);
        }

        return this;
    }

    public CentreFrameEncoder tradingDay(final CharSequence src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 137, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 137 + start, (byte)0);
        }

        return this;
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


    public CentreFrameEncoder seedDay(final int index, final byte value)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 145 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String seedDayCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public CentreFrameEncoder putSeedDay(final byte[] src, final int srcOffset)
    {
        final int length = 8;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 145, src, srcOffset, length);

        return this;
    }

    public CentreFrameEncoder seedDay(final String src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 145, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 145 + start, (byte)0);
        }

        return this;
    }

    public CentreFrameEncoder seedDay(final CharSequence src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 145, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 145 + start, (byte)0);
        }

        return this;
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

    public CentreFrameEncoder adjustRevision(final long value)
    {
        buffer.putLong(offset + 153, value, BYTE_ORDER);
        return this;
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

    public CentreFrameEncoder forward(final double value)
    {
        buffer.putDouble(offset + 161, value, BYTE_ORDER);
        return this;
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

    public CentreFrameEncoder tau(final double value)
    {
        buffer.putDouble(offset + 169, value, BYTE_ORDER);
        return this;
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

    public CentreFrameEncoder records(final int value)
    {
        buffer.putInt(offset + 177, value, BYTE_ORDER);
        return this;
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

    public CentreFrameEncoder z(final double value)
    {
        buffer.putDouble(offset + 181, value, BYTE_ORDER);
        return this;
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

    public CentreFrameEncoder halfLifeS(final double value)
    {
        buffer.putDouble(offset + 189, value, BYTE_ORDER);
        return this;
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

    public CentreFrameEncoder floorLag(final double value)
    {
        buffer.putDouble(offset + 197, value, BYTE_ORDER);
        return this;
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

    public CentreFrameEncoder floorLoo(final double value)
    {
        buffer.putDouble(offset + 205, value, BYTE_ORDER);
        return this;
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

    public CentreFrameEncoder spreadRef(final double value)
    {
        buffer.putDouble(offset + 213, value, BYTE_ORDER);
        return this;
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

    public CentreFrameEncoder optionTick(final double value)
    {
        buffer.putDouble(offset + 221, value, BYTE_ORDER);
        return this;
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


    public CentreFrameEncoder error(final int index, final byte value)
    {
        if (index < 0 || index >= 128)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 229 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String errorCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public CentreFrameEncoder putError(final byte[] src, final int srcOffset)
    {
        final int length = 128;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 229, src, srcOffset, length);

        return this;
    }

    public CentreFrameEncoder error(final String src)
    {
        final int length = 128;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 229, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 229 + start, (byte)0);
        }

        return this;
    }

    public CentreFrameEncoder error(final CharSequence src)
    {
        final int length = 128;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 229, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 229 + start, (byte)0);
        }

        return this;
    }

    private final CenterEncoder center = new CenterEncoder(this);

    public static long centerId()
    {
        return 30;
    }

    /**
     * fitted centre on SurfaceCenter.KGRID
     *
     * @param count of times the group will be encoded.
     * @return CenterEncoder : encoder for the group.
     */
    public CenterEncoder centerCount(final int count)
    {
        center.wrap(buffer, count);
        return center;
    }

    /**
     * fitted centre on SurfaceCenter.KGRID
     */

    public static final class CenterEncoder
    {
        public static final int HEADER_SIZE = 4;
        private final CentreFrameEncoder parentMessage;
        private MutableDirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int initialLimit;

        CenterEncoder(final CentreFrameEncoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final MutableDirectBuffer buffer, final int count)
        {
            if (count < 0 || count > 65534)
            {
                throw new IllegalArgumentException("count outside allowed range: count=" + count);
            }

            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            this.count = count;
            final int limit = parentMessage.limit();
            initialLimit = limit;
            parentMessage.limit(limit + HEADER_SIZE);
            buffer.putShort(limit + 0, (short)8, BYTE_ORDER);
            buffer.putShort(limit + 2, (short)count, BYTE_ORDER);
        }

        public CenterEncoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + sbeBlockLength());
            ++index;

            return this;
        }

        public int resetCountToIndex()
        {
            count = index;
            buffer.putShort(initialLimit + 2, (short)count, BYTE_ORDER);

            return count;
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

        public CenterEncoder value(final double value)
        {
            buffer.putDouble(offset + 0, value, BYTE_ORDER);
            return this;
        }

    }

    private final AdjustEncoder adjust = new AdjustEncoder(this);

    public static long adjustId()
    {
        return 40;
    }

    /**
     * manual offsets by strike, ascending, linear in ln K between them (33 §5); centre at K = center(ln K/F) + offset(K)
     *
     * @param count of times the group will be encoded.
     * @return AdjustEncoder : encoder for the group.
     */
    public AdjustEncoder adjustCount(final int count)
    {
        adjust.wrap(buffer, count);
        return adjust;
    }

    /**
     * manual offsets by strike, ascending, linear in ln K between them (33 §5); centre at K = center(ln K/F) + offset(K)
     */

    public static final class AdjustEncoder
    {
        public static final int HEADER_SIZE = 4;
        private final CentreFrameEncoder parentMessage;
        private MutableDirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int initialLimit;

        AdjustEncoder(final CentreFrameEncoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final MutableDirectBuffer buffer, final int count)
        {
            if (count < 0 || count > 65534)
            {
                throw new IllegalArgumentException("count outside allowed range: count=" + count);
            }

            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            this.count = count;
            final int limit = parentMessage.limit();
            initialLimit = limit;
            parentMessage.limit(limit + HEADER_SIZE);
            buffer.putShort(limit + 0, (short)16, BYTE_ORDER);
            buffer.putShort(limit + 2, (short)count, BYTE_ORDER);
        }

        public AdjustEncoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + sbeBlockLength());
            ++index;

            return this;
        }

        public int resetCountToIndex()
        {
            count = index;
            buffer.putShort(initialLimit + 2, (short)count, BYTE_ORDER);

            return count;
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

        public AdjustEncoder strike(final double value)
        {
            buffer.putDouble(offset + 0, value, BYTE_ORDER);
            return this;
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

        public AdjustEncoder offset(final double value)
        {
            buffer.putDouble(offset + 8, value, BYTE_ORDER);
            return this;
        }

    }

    private final SLagEncoder sLag = new SLagEncoder(this);

    public static long sLagId()
    {
        return 50;
    }

    public SLagEncoder sLagCount(final int count)
    {
        sLag.wrap(buffer, count);
        return sLag;
    }

    public static final class SLagEncoder
    {
        public static final int HEADER_SIZE = 4;
        private final CentreFrameEncoder parentMessage;
        private MutableDirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int initialLimit;

        SLagEncoder(final CentreFrameEncoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final MutableDirectBuffer buffer, final int count)
        {
            if (count < 0 || count > 65534)
            {
                throw new IllegalArgumentException("count outside allowed range: count=" + count);
            }

            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            this.count = count;
            final int limit = parentMessage.limit();
            initialLimit = limit;
            parentMessage.limit(limit + HEADER_SIZE);
            buffer.putShort(limit + 0, (short)8, BYTE_ORDER);
            buffer.putShort(limit + 2, (short)count, BYTE_ORDER);
        }

        public SLagEncoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + sbeBlockLength());
            ++index;

            return this;
        }

        public int resetCountToIndex()
        {
            count = index;
            buffer.putShort(initialLimit + 2, (short)count, BYTE_ORDER);

            return count;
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

        public SLagEncoder value(final double value)
        {
            buffer.putDouble(offset + 0, value, BYTE_ORDER);
            return this;
        }

    }

    private final SLooEncoder sLoo = new SLooEncoder(this);

    public static long sLooId()
    {
        return 60;
    }

    public SLooEncoder sLooCount(final int count)
    {
        sLoo.wrap(buffer, count);
        return sLoo;
    }

    public static final class SLooEncoder
    {
        public static final int HEADER_SIZE = 4;
        private final CentreFrameEncoder parentMessage;
        private MutableDirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int initialLimit;

        SLooEncoder(final CentreFrameEncoder parentMessage)
        {
            this.parentMessage = parentMessage;
        }

        public void wrap(final MutableDirectBuffer buffer, final int count)
        {
            if (count < 0 || count > 65534)
            {
                throw new IllegalArgumentException("count outside allowed range: count=" + count);
            }

            if (buffer != this.buffer)
            {
                this.buffer = buffer;
            }

            index = 0;
            this.count = count;
            final int limit = parentMessage.limit();
            initialLimit = limit;
            parentMessage.limit(limit + HEADER_SIZE);
            buffer.putShort(limit + 0, (short)8, BYTE_ORDER);
            buffer.putShort(limit + 2, (short)count, BYTE_ORDER);
        }

        public SLooEncoder next()
        {
            if (index >= count)
            {
                throw new java.util.NoSuchElementException();
            }

            offset = parentMessage.limit();
            parentMessage.limit(offset + sbeBlockLength());
            ++index;

            return this;
        }

        public int resetCountToIndex()
        {
            count = index;
            buffer.putShort(initialLimit + 2, (short)count, BYTE_ORDER);

            return count;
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

        public SLooEncoder value(final double value)
        {
            buffer.putDouble(offset + 0, value, BYTE_ORDER);
            return this;
        }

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

        final CentreFrameDecoder decoder = new CentreFrameDecoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
