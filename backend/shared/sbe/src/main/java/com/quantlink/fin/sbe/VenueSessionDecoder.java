/* Generated SBE (Simple Binary Encoding) message codec. */
package com.quantlink.fin.sbe;

import org.agrona.DirectBuffer;


/**
 * Venue/adapter session, lease and stream sequence high-water marks
 */
@SuppressWarnings("all")
public final class VenueSessionDecoder
{
    public static final int BLOCK_LENGTH = 259;
    public static final int TEMPLATE_ID = 28;
    public static final int SCHEMA_ID = 1;
    public static final int SCHEMA_VERSION = 0;
    public static final String SEMANTIC_VERSION = "0.1.0";
    public static final java.nio.ByteOrder BYTE_ORDER = java.nio.ByteOrder.LITTLE_ENDIAN;

    private final VenueSessionDecoder parentMessage = this;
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

    public VenueSessionDecoder wrap(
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

    public VenueSessionDecoder wrapAndApplyHeader(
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

    public VenueSessionDecoder sbeRewind()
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


    public byte counterpartyId(final int index)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 0 + (index * 1);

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

        buffer.getBytes(offset + 0, dst, dstOffset, length);

        return length;
    }

    public String counterpartyId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 0, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getCounterpartyId(final Appendable value)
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


    public byte accountId(final int index)
    {
        if (index < 0 || index >= 16)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 32 + (index * 1);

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

        buffer.getBytes(offset + 32, dst, dstOffset, length);

        return length;
    }

    public String accountId()
    {
        final byte[] dst = new byte[16];
        buffer.getBytes(offset + 32, dst, 0, 16);

        int end = 0;
        for (; end < 16 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getAccountId(final Appendable value)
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


    public byte orsId(final int index)
    {
        if (index < 0 || index >= 32)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 48 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String orsIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getOrsId(final byte[] dst, final int dstOffset)
    {
        final int length = 32;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 48, dst, dstOffset, length);

        return length;
    }

    public String orsId()
    {
        final byte[] dst = new byte[32];
        buffer.getBytes(offset + 48, dst, 0, 32);

        int end = 0;
        for (; end < 32 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getOrsId(final Appendable value)
    {
        for (int i = 0; i < 32; ++i)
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

        return 32;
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

    public long sourceSessionId()
    {
        return buffer.getLong(offset + 80, BYTE_ORDER);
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

    public long sourcePublicationEpoch()
    {
        return buffer.getLong(offset + 88, BYTE_ORDER);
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

    public long fencingToken()
    {
        return buffer.getLong(offset + 96, BYTE_ORDER);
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


    public byte tradingDay(final int index)
    {
        if (index < 0 || index >= 8)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 104 + (index * 1);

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

        buffer.getBytes(offset + 104, dst, dstOffset, length);

        return length;
    }

    public String tradingDay()
    {
        final byte[] dst = new byte[8];
        buffer.getBytes(offset + 104, dst, 0, 8);

        int end = 0;
        for (; end < 8 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getTradingDay(final Appendable value)
    {
        for (int i = 0; i < 8; ++i)
        {
            final int c = buffer.getByte(offset + 104 + i) & 0xFF;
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

    public short loginStateRaw()
    {
        return ((short)(buffer.getByte(offset + 112) & 0xFF));
    }

    public GatewayState loginState()
    {
        return GatewayState.get(((short)(buffer.getByte(offset + 112) & 0xFF)));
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

    public short settlementStateRaw()
    {
        return ((short)(buffer.getByte(offset + 113) & 0xFF));
    }

    public SettlementState settlementState()
    {
        return SettlementState.get(((short)(buffer.getByte(offset + 113) & 0xFF)));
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

    public long leaseExpiry()
    {
        return buffer.getLong(offset + 114, BYTE_ORDER);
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


    public byte adapterSessionId(final int index)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 122 + (index * 1);

        return buffer.getByte(pos);
    }


    public static String adapterSessionIdCharacterEncoding()
    {
        return java.nio.charset.StandardCharsets.US_ASCII.name();
    }

    public int getAdapterSessionId(final byte[] dst, final int dstOffset)
    {
        final int length = 64;
        if (dstOffset < 0 || dstOffset > (dst.length - length))
        {
            throw new IndexOutOfBoundsException("Copy will go out of range: offset=" + dstOffset);
        }

        buffer.getBytes(offset + 122, dst, dstOffset, length);

        return length;
    }

    public String adapterSessionId()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 122, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getAdapterSessionId(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 122 + i) & 0xFF;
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

    public short stateRaw()
    {
        return ((short)(buffer.getByte(offset + 186) & 0xFF));
    }

    public VenueSessionState state()
    {
        return VenueSessionState.get(((short)(buffer.getByte(offset + 186) & 0xFF)));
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


    public byte reason(final int index)
    {
        if (index < 0 || index >= 64)
        {
            throw new IndexOutOfBoundsException("index out of range: index=" + index);
        }

        final int pos = offset + 187 + (index * 1);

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

        buffer.getBytes(offset + 187, dst, dstOffset, length);

        return length;
    }

    public String reason()
    {
        final byte[] dst = new byte[64];
        buffer.getBytes(offset + 187, dst, 0, 64);

        int end = 0;
        for (; end < 64 && dst[end] != 0; ++end);

        return new String(dst, 0, end, java.nio.charset.StandardCharsets.US_ASCII);
    }


    public int getReason(final Appendable value)
    {
        for (int i = 0; i < 64; ++i)
        {
            final int c = buffer.getByte(offset + 187 + i) & 0xFF;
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

    public long timestamp()
    {
        return buffer.getLong(offset + 251, BYTE_ORDER);
    }


    private final LastSeqByStreamDecoder lastSeqByStream = new LastSeqByStreamDecoder(this);

    public static long lastSeqByStreamDecoderId()
    {
        return 20;
    }

    public static int lastSeqByStreamDecoderSinceVersion()
    {
        return 0;
    }

    public LastSeqByStreamDecoder lastSeqByStream()
    {
        lastSeqByStream.wrap(buffer);
        return lastSeqByStream;
    }

    public static final class LastSeqByStreamDecoder
        implements Iterable<LastSeqByStreamDecoder>, java.util.Iterator<LastSeqByStreamDecoder>
    {
        public static final int HEADER_SIZE = 4;
        private final VenueSessionDecoder parentMessage;
        private DirectBuffer buffer;
        private int count;
        private int index;
        private int offset;
        private int blockLength;

        LastSeqByStreamDecoder(final VenueSessionDecoder parentMessage)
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

        public LastSeqByStreamDecoder next()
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
            return 12;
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

        public java.util.Iterator<LastSeqByStreamDecoder> iterator()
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

        public long streamId()
        {
            return (buffer.getInt(offset + 0, BYTE_ORDER) & 0xFFFF_FFFFL);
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

        public long lastSeq()
        {
            return buffer.getLong(offset + 4, BYTE_ORDER);
        }


        public StringBuilder appendTo(final StringBuilder builder)
        {
            if (null == buffer)
            {
                return builder;
            }

            builder.append('(');
            builder.append("streamId=");
            builder.append(this.streamId());
            builder.append('|');
            builder.append("lastSeq=");
            builder.append(this.lastSeq());
            builder.append(')');

            return builder;
        }
        
        public LastSeqByStreamDecoder sbeSkip()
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

        final VenueSessionDecoder decoder = new VenueSessionDecoder();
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
        builder.append("[VenueSession](sbeTemplateId=");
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
        builder.append("counterpartyId=");
        for (int i = 0; i < counterpartyIdLength() && this.counterpartyId(i) > 0; i++)
        {
            builder.append((char)this.counterpartyId(i));
        }
        builder.append('|');
        builder.append("accountId=");
        for (int i = 0; i < accountIdLength() && this.accountId(i) > 0; i++)
        {
            builder.append((char)this.accountId(i));
        }
        builder.append('|');
        builder.append("orsId=");
        for (int i = 0; i < orsIdLength() && this.orsId(i) > 0; i++)
        {
            builder.append((char)this.orsId(i));
        }
        builder.append('|');
        builder.append("sourceSessionId=");
        builder.append(this.sourceSessionId());
        builder.append('|');
        builder.append("sourcePublicationEpoch=");
        builder.append(this.sourcePublicationEpoch());
        builder.append('|');
        builder.append("fencingToken=");
        builder.append(this.fencingToken());
        builder.append('|');
        builder.append("tradingDay=");
        for (int i = 0; i < tradingDayLength() && this.tradingDay(i) > 0; i++)
        {
            builder.append((char)this.tradingDay(i));
        }
        builder.append('|');
        builder.append("loginState=");
        builder.append(this.loginState());
        builder.append('|');
        builder.append("settlementState=");
        builder.append(this.settlementState());
        builder.append('|');
        builder.append("leaseExpiry=");
        builder.append(this.leaseExpiry());
        builder.append('|');
        builder.append("adapterSessionId=");
        for (int i = 0; i < adapterSessionIdLength() && this.adapterSessionId(i) > 0; i++)
        {
            builder.append((char)this.adapterSessionId(i));
        }
        builder.append('|');
        builder.append("state=");
        builder.append(this.state());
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
        builder.append("lastSeqByStream=[");
        final int lastSeqByStreamOriginalOffset = lastSeqByStream.offset;
        final int lastSeqByStreamOriginalIndex = lastSeqByStream.index;
        final LastSeqByStreamDecoder lastSeqByStream = this.lastSeqByStream();
        if (lastSeqByStream.count() > 0)
        {
            while (lastSeqByStream.hasNext())
            {
                lastSeqByStream.next().appendTo(builder);
                builder.append(',');
            }
            builder.setLength(builder.length() - 1);
        }
        lastSeqByStream.offset = lastSeqByStreamOriginalOffset;
        lastSeqByStream.index = lastSeqByStreamOriginalIndex;
        builder.append(']');

        limit(originalLimit);

        return builder;
    }
    
    public VenueSessionDecoder sbeSkip()
    {
        sbeRewind();
        LastSeqByStreamDecoder lastSeqByStream = this.lastSeqByStream();
        if (lastSeqByStream.count() > 0)
        {
            while (lastSeqByStream.hasNext())
            {
                lastSeqByStream.next();
                lastSeqByStream.sbeSkip();
            }
        }

        return this;
    }
}
