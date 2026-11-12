/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.MutableDirectBuffer;


/**
 * Venue/adapter session, lease and stream sequence high-water marks
 */
@SuppressWarnings("all")
public final class VenueSessionEncoder
{
    public static final int BLOCK_LENGTH = 259;
    public static final int TEMPLATE_ID = 28;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final VenueSessionEncoder parentMessage = this;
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

    public VenueSessionEncoder wrap(final MutableDirectBuffer buffer, final int offset)
    {
        if (buffer != this.buffer)
        {
            this.buffer = buffer;
        }
        this.offset = offset;
        limit(offset + BLOCK_LENGTH);

        return this;
    }

    public VenueSessionEncoder wrapAndApplyHeader(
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

    public static int counterpartyIdId()
    {
        return 1;
    }

    public static int counterpartyIdSinceVersion()
    {
        return 0;
    }

    public static int counterpartyIdEncodingOffset()
    {
        return 0;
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


    public VenueSessionEncoder counterpartyId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String counterpartyIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public VenueSessionEncoder putCounterpartyId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 0, src, srcOffset, length);

        return this;
    }

    public VenueSessionEncoder counterpartyId(final String src)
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

    public VenueSessionEncoder counterpartyId(final CharSequence src)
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

    public static int accountIdId()
    {
        return 2;
    }

    public static int accountIdSinceVersion()
    {
        return 0;
    }

    public static int accountIdEncodingOffset()
    {
        return 32;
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


    public VenueSessionEncoder accountId(final int index, final byte value)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 32 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String accountIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public VenueSessionEncoder putAccountId(final byte[] src, final int srcOffset)
    {
        final int length = 16;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 32, src, srcOffset, length);

        return this;
    }

    public VenueSessionEncoder accountId(final String src)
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

    public VenueSessionEncoder accountId(final CharSequence src)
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

    public static int orsIdId()
    {
        return 3;
    }

    public static int orsIdSinceVersion()
    {
        return 0;
    }

    public static int orsIdEncodingOffset()
    {
        return 48;
    }

    public static int orsIdEncodingLength()
    {
        return 32;
    }

    public static String orsIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte orsIdNullValue()
    {
        return (byte)0;
    }

    public static byte orsIdMinValue()
    {
        return (byte)32;
    }

    public static byte orsIdMaxValue()
    {
        return (byte)126;
    }

    public static int orsIdLength()
    {
        return 32;
    }


    public VenueSessionEncoder orsId(final int index, final byte value)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 48 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String orsIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public VenueSessionEncoder putOrsId(final byte[] src, final int srcOffset)
    {
        final int length = 32;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 48, src, srcOffset, length);

        return this;
    }

    public VenueSessionEncoder orsId(final String src)
    {
        final int length = 32;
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

    public VenueSessionEncoder orsId(final CharSequence src)
    {
        final int length = 32;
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

    public static int sourceSessionIdId()
    {
        return 4;
    }

    public static int sourceSessionIdSinceVersion()
    {
        return 0;
    }

    public static int sourceSessionIdEncodingOffset()
    {
        return 80;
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

    public VenueSessionEncoder sourceSessionId(final long value)
    {
        buffer.putLong(offset + 80, value, BYTE_ORDER);
        return this;
    }


    public static int sourcePublicationEpochId()
    {
        return 5;
    }

    public static int sourcePublicationEpochSinceVersion()
    {
        return 0;
    }

    public static int sourcePublicationEpochEncodingOffset()
    {
        return 88;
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

    public VenueSessionEncoder sourcePublicationEpoch(final long value)
    {
        buffer.putLong(offset + 88, value, BYTE_ORDER);
        return this;
    }


    public static int fencingTokenId()
    {
        return 6;
    }

    public static int fencingTokenSinceVersion()
    {
        return 0;
    }

    public static int fencingTokenEncodingOffset()
    {
        return 96;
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

    public VenueSessionEncoder fencingToken(final long value)
    {
        buffer.putLong(offset + 96, value, BYTE_ORDER);
        return this;
    }


    public static int tradingDayId()
    {
        return 7;
    }

    public static int tradingDaySinceVersion()
    {
        return 0;
    }

    public static int tradingDayEncodingOffset()
    {
        return 104;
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


    public VenueSessionEncoder tradingDay(final int index, final byte value)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 104 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String tradingDayCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public VenueSessionEncoder putTradingDay(final byte[] src, final int srcOffset)
    {
        final int length = 8;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 104, src, srcOffset, length);

        return this;
    }

    public VenueSessionEncoder tradingDay(final String src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 104, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 104 + start, (byte)0);
        }

        return this;
    }

    public VenueSessionEncoder tradingDay(final CharSequence src)
    {
        final int length = 8;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 104, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 104 + start, (byte)0);
        }

        return this;
    }

    public static int loginStateId()
    {
        return 8;
    }

    public static int loginStateSinceVersion()
    {
        return 0;
    }

    public static int loginStateEncodingOffset()
    {
        return 112;
    }

    public static int loginStateEncodingLength()
    {
        return 1;
    }

    public static String loginStateMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public VenueSessionEncoder loginState(final GatewayState value)
    {
        buffer.putByte(offset + 112, (byte)value.value());
        return this;
    }

    public static int settlementStateId()
    {
        return 9;
    }

    public static int settlementStateSinceVersion()
    {
        return 0;
    }

    public static int settlementStateEncodingOffset()
    {
        return 113;
    }

    public static int settlementStateEncodingLength()
    {
        return 1;
    }

    public static String settlementStateMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public VenueSessionEncoder settlementState(final SettlementState value)
    {
        buffer.putByte(offset + 113, (byte)value.value());
        return this;
    }

    public static int leaseExpiryId()
    {
        return 10;
    }

    public static int leaseExpirySinceVersion()
    {
        return 0;
    }

    public static int leaseExpiryEncodingOffset()
    {
        return 114;
    }

    public static int leaseExpiryEncodingLength()
    {
        return 8;
    }

    public static String leaseExpiryMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static long leaseExpiryNullValue()
    {
        return 0xffffffffffffffffL;
    }

    public static long leaseExpiryMinValue()
    {
        return 0x0L;
    }

    public static long leaseExpiryMaxValue()
    {
        return 0xfffffffffffffffeL;
    }

    public VenueSessionEncoder leaseExpiry(final long value)
    {
        buffer.putLong(offset + 114, value, BYTE_ORDER);
        return this;
    }


    public static int adapterSessionIdId()
    {
        return 11;
    }

    public static int adapterSessionIdSinceVersion()
    {
        return 0;
    }

    public static int adapterSessionIdEncodingOffset()
    {
        return 122;
    }

    public static int adapterSessionIdEncodingLength()
    {
        return 64;
    }

    public static String adapterSessionIdMetaAttribute(final MetaAttribute metaAttribute)
    {
        if (MetaAttribute.PRESENCE == metaAttribute)
        {
            return "required";
        }

        return "";
    }

    public static byte adapterSessionIdNullValue()
    {
        return (byte)0;
    }

    public static byte adapterSessionIdMinValue()
    {
        return (byte)32;
    }

    public static byte adapterSessionIdMaxValue()
    {
        return (byte)126;
    }

    public static int adapterSessionIdLength()
    {
        return 64;
    }


    public VenueSessionEncoder adapterSessionId(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 122 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String adapterSessionIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public VenueSessionEncoder putAdapterSessionId(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 122, src, srcOffset, length);

        return this;
    }

    public VenueSessionEncoder adapterSessionId(final String src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 122, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 122 + start, (byte)0);
        }

        return this;
    }

    public VenueSessionEncoder adapterSessionId(final CharSequence src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 122, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 122 + start, (byte)0);
        }

        return this;
    }

    public static int stateId()
    {
        return 12;
    }

    public static int stateSinceVersion()
    {
        return 0;
    }

    public static int stateEncodingOffset()
    {
        return 186;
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

    public VenueSessionEncoder state(final VenueSessionState value)
    {
        buffer.putByte(offset + 186, (byte)value.value());
        return this;
    }

    public static int reasonId()
    {
        return 13;
    }

    public static int reasonSinceVersion()
    {
        return 0;
    }

    public static int reasonEncodingOffset()
    {
        return 187;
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


    public VenueSessionEncoder reason(final int index, final byte value)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 187 + (index * 1);
        buffer.putByte(pos, value);

        return this;
    }

    public static String reasonCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public VenueSessionEncoder putReason(final byte[] src, final int srcOffset)
    {
        final int length = 64;
        if (srcOffset < 0 || srcOffset > (src.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + srcOffset);
        }

        buffer.putBytes(offset + 187, src, srcOffset, length);

        return this;
    }

    public VenueSessionEncoder reason(final String src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("String too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 187, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 187 + start, (byte)0);
        }

        return this;
    }

    public VenueSessionEncoder reason(final CharSequence src)
    {
        final int length = 64;
        final int srcLength = null == src ? 0 : src.length();
        if (srcLength > length)
        {
            throw new IndexOutOfBoundsException("CharSequence too large for copy: byte length=" + srcLength);
        }

        buffer.putStringWithoutLengthAscii(offset + 187, src);

        for (int start = srcLength; start < length; ++start)
        {
            buffer.putByte(offset + 187 + start, (byte)0);
        }

        return this;
    }

    public static int timestampId()
    {
        return 14;
    }

    public static int timestampSinceVersion()
    {
        return 0;
    }

    public static int timestampEncodingOffset()
    {
        return 251;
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

    public VenueSessionEncoder timestamp(final long value)
    {
        buffer.putLong(offset + 251, value, BYTE_ORDER);
        return this;
    }


    private final LastSeqByStreamEncoder lastSeqByStream = new LastSeqByStreamEncoder(this);

    public static long lastSeqByStreamId()
    {
        return 20;
    }

    public LastSeqByStreamEncoder lastSeqByStreamCount(final int count)
    {
        lastSeqByStream.wrap(buffer, count);
        return lastSeqByStream;
    }

    public static final class LastSeqByStreamEncoder
    {
        public static final int HEADER_SIZE = 4;
        private final VenueSessionEncoder parentMessage;
        private MutableDirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int initialLimit;

        LastSeqByStreamEncoder(final VenueSessionEncoder parentMessage)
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
            buffer.putShort(limit + 0, (short)12, BYTE_ORDER);
            buffer.putShort(limit + 2, (short)count, BYTE_ORDER);
        }

        public LastSeqByStreamEncoder next()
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
            return 12;
        }

        public static int streamIdId()
        {
            return 21;
        }

        public static int streamIdSinceVersion()
        {
            return 0;
        }

        public static int streamIdEncodingOffset()
        {
            return 0;
        }

        public static int streamIdEncodingLength()
        {
            return 4;
        }

        public static String streamIdMetaAttribute(final MetaAttribute metaAttribute)
        {
            if (MetaAttribute.PRESENCE == metaAttribute)
            {
                return "required";
            }

            return "";
        }

        public static long streamIdNullValue()
        {
            return 4294967295L;
        }

        public static long streamIdMinValue()
        {
            return 0L;
        }

        public static long streamIdMaxValue()
        {
            return 4294967294L;
        }

        public LastSeqByStreamEncoder streamId(final long value)
        {
            buffer.putInt(offset + 0, (int)value, BYTE_ORDER);
            return this;
        }


        public static int lastSeqId()
        {
            return 22;
        }

        public static int lastSeqSinceVersion()
        {
            return 0;
        }

        public static int lastSeqEncodingOffset()
        {
            return 4;
        }

        public static int lastSeqEncodingLength()
        {
            return 8;
        }

        public static String lastSeqMetaAttribute(final MetaAttribute metaAttribute)
        {
            if (MetaAttribute.PRESENCE == metaAttribute)
            {
                return "required";
            }

            return "";
        }

        public static long lastSeqNullValue()
        {
            return 0xffffffffffffffffL;
        }

        public static long lastSeqMinValue()
        {
            return 0x0L;
        }

        public static long lastSeqMaxValue()
        {
            return 0xfffffffffffffffeL;
        }

        public LastSeqByStreamEncoder lastSeq(final long value)
        {
            buffer.putLong(offset + 4, value, BYTE_ORDER);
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

        final VenueSessionDecoder decoder = new VenueSessionDecoder();
        decoder.wrap(buffer, offset, BLOCK_LENGTH, SCHEMA_VERSION);

        return decoder.appendTo(builder);
    }
}
