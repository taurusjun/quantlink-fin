package com.quantlink.fin.aeron;

import com.quantlink.fin.sbe.AccountSnapshotEncoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import io.aeron.Aeron;
import io.aeron.Publication;
import org.agrona.concurrent.UnsafeBuffer;

/**
 * Publishes a counter-authoritative account funds snapshot on the shared
 * AccountSnapshot stream. Used by the Java simulated venues so their accounts
 * have the same truth source as the CTP adapter.
 */
public final class AccountSnapshotPublisher implements AutoCloseable {
    private final Publication publication;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[512]);

    public AccountSnapshotPublisher(Aeron aeron) {
        this(aeron, AeronStreams.CHANNEL, AeronStreams.ACCOUNT_SNAPSHOT);
    }

    public AccountSnapshotPublisher(Aeron aeron, String channel, int streamId) {
        this.publication = aeron.addPublication(channel, streamId);
    }

    public boolean publish(String accountId, double balance, double available, double margin,
                           double frozenMargin, double commission, double closeProfit,
                           double positionProfit, double deposit, double withdraw,
                           long timestampNanos) {
        if (accountId == null || accountId.isBlank()) return false;
        AccountSnapshotEncoder encoder = new AccountSnapshotEncoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .accountId(accountId)
            .balance(balance)
            .available(available)
            .margin(margin)
            .frozenMargin(frozenMargin)
            .commission(commission)
            .closeProfit(closeProfit)
            .positionProfit(positionProfit)
            .timestamp(timestampNanos)
            .deposit(deposit)
            .withdraw(withdraw);
        long result = publication.offer(buffer, 0, encoder.encodedLength());
        return result >= 0;
    }

    public boolean isConnected() {
        return publication.isConnected();
    }

    @Override
    public void close() {
        publication.close();
    }
}
