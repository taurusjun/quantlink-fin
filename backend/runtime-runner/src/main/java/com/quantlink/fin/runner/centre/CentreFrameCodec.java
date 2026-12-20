package com.quantlink.fin.runner.centre;

import com.quantlink.fin.runtime.panel.center.BandProfile;
import com.quantlink.fin.runtime.panel.center.StrikeOffsets;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import com.quantlink.fin.sbe.CentreFrameDecoder;
import com.quantlink.fin.sbe.CentreFrameEncoder;
import com.quantlink.fin.sbe.CentreStatus;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import org.agrona.DirectBuffer;
import org.agrona.MutableDirectBuffer;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/** SBE encoding of {@link CentreFrame}: one message per chain per minute, a few kilobytes. */
public final class CentreFrameCodec {
    /** 161 grid points twice and two band profiles of doubles, with headroom. */
    public static final int MAX_LENGTH = 16 * 1024;
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    private final MessageHeaderEncoder headerEncoder = new MessageHeaderEncoder();
    private final CentreFrameEncoder encoder = new CentreFrameEncoder();
    private final MessageHeaderDecoder headerDecoder = new MessageHeaderDecoder();
    private final CentreFrameDecoder decoder = new CentreFrameDecoder();

    /** @return the encoded length, header included */
    public int encode(CentreFrame frame, MutableDirectBuffer buffer, int offset) {
        SurfaceCenter.View view = frame.view();
        encoder.wrapAndApplyHeader(buffer, offset, headerEncoder)
            .chainId(frame.chainId())
            .product(frame.product())
            .scheme(frame.scheme())
            .status(CentreStatus.valueOf(frame.status().name()))
            .seq(frame.seq())
            .publishedAt(frame.publishedAt())
            .atMs(view == null ? 0 : view.atMs())
            .tradingDay(view == null ? "" : view.tradingDay().format(DAY))
            .seedDay(view == null ? "" : view.seedDay().format(DAY))
            .adjustRevision(frame.adjustRevision())
            .forward(view == null ? Double.NaN : view.forward())
            .tau(view == null ? Double.NaN : view.tau())
            .records(view == null ? 0 : view.records())
            .z(view == null ? Double.NaN : view.profile().z())
            .halfLifeS(frame.halfLifeS())
            .floorLag(frame.floorLag())
            .floorLoo(frame.floorLoo())
            .spreadRef(frame.spreadRef())
            .optionTick(frame.optionTick())
            .error(ascii(frame.error(), CentreFrameEncoder.errorLength()));
        double[] center = view == null ? new double[0] : view.center();
        CentreFrameEncoder.CenterEncoder centerGroup = encoder.centerCount(center.length);
        for (double value : center) centerGroup.next().value(value);
        StrikeOffsets adjust = view == null ? StrikeOffsets.NONE : view.adjust();
        double[] strikes = adjust.strikes();
        double[] offsets = adjust.offsets();
        CentreFrameEncoder.AdjustEncoder adjustGroup = encoder.adjustCount(strikes.length);
        for (int i = 0; i < strikes.length; i++) adjustGroup.next().strike(strikes[i]).offset(offsets[i]);
        double[] lag = view == null ? new double[0] : view.profile().sLag();
        CentreFrameEncoder.SLagEncoder lagGroup = encoder.sLagCount(lag.length);
        for (double value : lag) lagGroup.next().value(value);
        double[] loo = view == null ? new double[0] : view.profile().sLoo();
        CentreFrameEncoder.SLooEncoder looGroup = encoder.sLooCount(loo.length);
        for (double value : loo) looGroup.next().value(value);
        return MessageHeaderEncoder.ENCODED_LENGTH + encoder.encodedLength();
    }

    /** The frame at {@code offset}, or null when the message there is not a centre frame. */
    public CentreFrame decode(DirectBuffer buffer, int offset) {
        headerDecoder.wrap(buffer, offset);
        if (headerDecoder.templateId() != CentreFrameDecoder.TEMPLATE_ID
            || headerDecoder.schemaId() != CentreFrameDecoder.SCHEMA_ID) {
            return null;
        }
        decoder.wrapAndApplyHeader(buffer, offset, headerDecoder);
        String chainId = decoder.chainId().trim();
        String product = decoder.product().trim();
        String scheme = decoder.scheme().trim();
        CentreFrame.Status status = CentreFrame.Status.valueOf(decoder.status().name());
        long seq = decoder.seq();
        long publishedAt = decoder.publishedAt();
        long atMs = decoder.atMs();
        String tradingDay = decoder.tradingDay().trim();
        String seedDay = decoder.seedDay().trim();
        long adjustRevision = decoder.adjustRevision();
        double forward = decoder.forward();
        double tau = decoder.tau();
        int records = decoder.records();
        double z = decoder.z();
        double halfLifeS = decoder.halfLifeS();
        double floorLag = decoder.floorLag();
        double floorLoo = decoder.floorLoo();
        double spreadRef = decoder.spreadRef();
        double optionTick = decoder.optionTick();
        String error = decoder.error().trim();
        double[] center = values(decoder.center());
        CentreFrameDecoder.AdjustDecoder adjustGroup = decoder.adjust();
        double[] strikes = new double[adjustGroup.count()];
        double[] offsets = new double[strikes.length];
        for (int i = 0; i < strikes.length; i++) {
            adjustGroup.next();
            strikes[i] = adjustGroup.strike();
            offsets[i] = adjustGroup.offset();
        }
        double[] lag = valuesLag(decoder.sLag());
        double[] loo = valuesLoo(decoder.sLoo());
        SurfaceCenter.View view = status == CentreFrame.Status.UNSUPPORTED || status == CentreFrame.Status.SEEDING
            ? null
            : new SurfaceCenter.View(atMs, LocalDate.parse(tradingDay, DAY), tau, forward, center,
                new BandProfile(z, lag, loo), LocalDate.parse(seedDay, DAY), status == CentreFrame.Status.READY,
                records, new StrikeOffsets(strikes, offsets));
        return new CentreFrame(chainId, product, scheme, status, seq, publishedAt, view,
            adjustRevision, halfLifeS, floorLag, floorLoo, spreadRef, optionTick, error);
    }

    private static double[] values(CentreFrameDecoder.CenterDecoder group) {
        double[] out = new double[group.count()];
        for (int i = 0; i < out.length; i++) out[i] = group.next().value();
        return out;
    }

    private static double[] valuesLag(CentreFrameDecoder.SLagDecoder group) {
        double[] out = new double[group.count()];
        for (int i = 0; i < out.length; i++) out[i] = group.next().value();
        return out;
    }

    private static double[] valuesLoo(CentreFrameDecoder.SLooDecoder group) {
        double[] out = new double[group.count()];
        for (int i = 0; i < out.length; i++) out[i] = group.next().value();
        return out;
    }

    /** Printable ASCII only, cut to the field: the field is US-ASCII and fixed length. */
    private static String ascii(String text, int length) {
        StringBuilder out = new StringBuilder(Math.min(text.length(), length));
        for (int i = 0; i < text.length() && out.length() < length; i++) {
            char c = text.charAt(i);
            out.append(c >= 0x20 && c < 0x7f ? c : '?');
        }
        return out.toString();
    }
}
