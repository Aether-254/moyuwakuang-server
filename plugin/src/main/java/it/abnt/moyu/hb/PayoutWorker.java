package it.abnt.moyu.hb;

import it.abnt.moyu.Money;
import it.abnt.moyu.db.PayoutStore;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Drains the outbox with a fixed endpoint/key and stored request fields. An ambiguous result
 * is looked up before retrying; every successful receipt is matched to the whole order.
 */
public final class PayoutWorker implements AutoCloseable {
    /** Errors that may clear up on their own; everything else needs a human. */
    private static final Set<String> RETRYABLE = Set.of(
            "RATE_LIMITED", "BALANCE_INSUFFICIENT", "DAILY_LIMIT_EXCEEDED", "TRANSFER_DISABLED", "INVALID_API_KEY", "INVALID_RESPONSE");

    private final PayoutStore store;
    private final HbClient hb;
    private final Consumer<String> alert;
    private long apiResumeNanos = System.nanoTime();
    private final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "moyu-payout");
        t.setDaemon(true);
        return t;
    });

    /** Rehearsal: every payout is sent with dryRun=true (checked by the API, never transferred). */
    private final boolean dryRun;

    public PayoutWorker(PayoutStore store, HbClient hb, Consumer<String> alert) {
        this(store, hb, alert, false);
    }

    public PayoutWorker(PayoutStore store, HbClient hb, Consumer<String> alert, boolean dryRun) {
        this.store = store;
        this.hb = hb;
        this.alert = alert;
        this.dryRun = dryRun;
    }

    public boolean dryRun() {
        return dryRun;
    }

    public void start() {
        exec.scheduleWithFixedDelay(this::drainSafely, 2, 3, TimeUnit.SECONDS);
    }

    /** Wakes the worker right away, e.g. just after a cash-out. */
    public void kick() {
        if (!exec.isShutdown()) exec.execute(this::drainSafely);
    }

    public int retryFailed() { return store.requeueFailed(hb.scope()); }

    private void drainSafely() {
        try {
            drain();
        } catch (RuntimeException e) {
            alert.accept("payout worker error: " + e);
        }
    }

    void drain() {
        if (!hb.configured()) return;
        for (PayoutStore.Payout p : store.due(20)) {
            if (Thread.currentThread().isInterrupted() || System.nanoTime() - apiResumeNanos < 0) break;
            process(p);
        }
    }

    void process(PayoutStore.Payout p) {
        var prepared = store.prepare(p.outNo(), hb.scope());
        if (prepared.isEmpty()) {
            alert.accept("payout " + p.outNo() + " not sent: check its status and original API key/endpoint");
            return;
        }
        p = prepared.get();
        long backoff = Math.min(300_000L, 10_000L << Math.min(p.attempts(), 5));
        HbClient.Result r;
        if (dryRun) {
            rehearse(p, backoff);
            return;
        }
        try {
            if (p.attempts() > 1) {
                r = hb.lookup(p.outNo());
                if (r.ok()) { receipt(p, r); return; }
                if (r.http() != 404 || !"TRANSFER_NOT_FOUND".equals(r.code())) {
                    handleError(p, r, backoff);
                    return;
                }
            }
            r = hb.transfer(p.outNo(), p.ldId(), p.username(), p.cents(), p.remark(), false);
        } catch (IOException e) {
            store.retryLater(p.outNo(), "I/O error; receipt must be reconciled before retry", backoff);
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (r.ok()) {
            receipt(p, r);
            return;
        }
        if ("OUT_TRANSFER_NO_CONFLICT".equals(r.code())) {
            // Same number, different body. Should never happen because the row is immutable; ask the API what it has.
            try {
                HbClient.Result l = hb.lookup(p.outNo());
                if (l.ok()) {
                    receipt(p, l);
                    return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (IOException ignored) {
                store.retryLater(p.outNo(), "Conflict lookup failed; awaiting reconciliation", backoff);
                return;
            }
            store.block(p.outNo(), "Conflicting outTransferNo; reconcile the original order");
            alert.accept("payout " + p.outNo() + " BLOCKED: conflicting remote order");
            return;
        }
        handleError(p, r, backoff);
    }

    /** Dry run: the API validates recipient and amount but moves no money, so there is nothing to look up later. */
    private void rehearse(PayoutStore.Payout p, long backoff) {
        HbClient.Result r;
        try {
            r = hb.transfer(p.outNo(), p.ldId(), p.username(), p.cents(), p.remark(), true);
        } catch (IOException e) {
            store.retryLater(p.outNo(), "I/O error during dry run", backoff);
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (!r.ok()) {
            handleError(p, r, backoff);
            return;
        }
        if (r.transfer().matches(p.outNo(), p.ldId(), p.username(), p.cents(), p.remark(), true)) {
            store.markDryRun(p.outNo());
            alert.accept("payout " + p.outNo() + " DRY RUN ok (" + p.username() + " " + Money.format(p.cents()) + "🐟, not transferred)");
        } else {
            store.block(p.outNo(), "Dry-run receipt differs from the frozen order");
            alert.accept("payout " + p.outNo() + " BLOCKED: dry-run receipt mismatch");
        }
    }

    private void receipt(PayoutStore.Payout p, HbClient.Result r) {
        HbClient.Transfer t = r.transfer();
        if (!t.matches(p.outNo(), p.ldId(), p.username(), p.cents(), p.remark(), false)) {
            store.block(p.outNo(), "Receipt differs from the frozen order; manual reconciliation required");
            alert.accept("payout " + p.outNo() + " BLOCKED: receipt mismatch");
        } else if ("sent".equals(t.status())) {
            store.markSent(p.outNo(), t.id());
        } else {
            store.block(p.outNo(), "Unexpected balance-transfer status; manual reconciliation required");
            alert.accept("payout " + p.outNo() + " BLOCKED: unexpected balance-transfer status");
        }
    }

    private void handleError(PayoutStore.Payout p, HbClient.Result r, long backoff) {
        if (r.http() >= 500 || r.http() == 429 || RETRYABLE.contains(r.code())) {
            long delay = Math.max(backoff, r.retryAfterMs());
            if (r.http() == 429 || "RATE_LIMITED".equals(r.code())) apiResumeNanos = System.nanoTime() + delay * 1_000_000L;
            store.retryLater(p.outNo(), r.code() + ": " + r.message(), delay);
            if (!"RATE_LIMITED".equals(r.code())) {
                alert.accept("payout " + p.outNo() + " delayed: " + r.code() + " " + r.message());
            }
            return;
        }
        fail(p, r.code() + ": " + r.message());
    }

    private void fail(PayoutStore.Payout p, String why) {
        store.markFailed(p.outNo(), why);
        alert.accept("payout " + p.outNo() + " FAILED (" + p.username() + " " + Money.format(p.cents()) + "🐟): " + why
                + " — fix and run /moyu payouts retry");
    }

    @Override
    public void close() {
        exec.shutdownNow();
        try {
            if (!exec.awaitTermination(25, TimeUnit.SECONDS)) alert.accept("payout worker did not stop within 25 seconds");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
