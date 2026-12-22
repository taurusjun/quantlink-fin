package com.quantlink.fin.runner.centre;

import com.quantlink.fin.sbe.InstantCurveFrameDecoder;
import com.quantlink.fin.sbe.InstantCurveFrameEncoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import org.agrona.DirectBuffer;
import org.agrona.MutableDirectBuffer;

/** SBE encoding of {@link InstantCurveFrame}, about 1.4 kilobytes. */
public final class InstantCurveFrameCodec {
    private final MessageHeaderEncoder headerEncoder = new MessageHeaderEncoder();
    private final InstantCurveFrameEncoder encoder = new InstantCurveFrameEncoder();
    private final MessageHeaderDecoder headerDecoder = new MessageHeaderDecoder();
    private final InstantCurveFrameDecoder decoder = new InstantCurveFrameDecoder();

    /** @return the encoded length, header included */
    public int encode(InstantCurveFrame frame, MutableDirectBuffer buffer, int offset) {
        encoder.wrapAndApplyHeader(buffer, offset, headerEncoder)
            .chainId(frame.chainId())
            .seq(frame.seq())
            .publishedAt(frame.publishedAt())
            .fittedAt(frame.fittedAt())
            .forward(frame.forward())
            .tau(frame.tau())
            .rate(frame.rate());
        InstantCurveFrameEncoder.IvEncoder group = encoder.ivCount(frame.iv().length);
        for (double value : frame.iv()) group.next().value(value);
        return MessageHeaderEncoder.ENCODED_LENGTH + encoder.encodedLength();
    }

    /** The frame at {@code offset}, or null when the message there is not an instant-curve frame. */
    public InstantCurveFrame decode(DirectBuffer buffer, int offset) {
        headerDecoder.wrap(buffer, offset);
        if (headerDecoder.templateId() != InstantCurveFrameDecoder.TEMPLATE_ID
            || headerDecoder.schemaId() != InstantCurveFrameDecoder.SCHEMA_ID) {
            return null;
        }
        decoder.wrapAndApplyHeader(buffer, offset, headerDecoder);
        String chainId = decoder.chainId().trim();
        long seq = decoder.seq();
        long publishedAt = decoder.publishedAt();
        long fittedAt = decoder.fittedAt();
        double forward = decoder.forward();
        double tau = decoder.tau();
        double rate = decoder.rate();
        InstantCurveFrameDecoder.IvDecoder group = decoder.iv();
        double[] iv = new double[group.count()];
        for (int i = 0; i < iv.length; i++) iv[i] = group.next().value();
        return new InstantCurveFrame(chainId, seq, publishedAt, fittedAt, forward, tau, rate, iv);
    }
}
