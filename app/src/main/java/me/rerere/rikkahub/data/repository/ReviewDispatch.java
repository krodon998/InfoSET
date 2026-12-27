package me.rerere.rikkahub.data.repository;

/** Pure decisions shared by startup recovery and WorkManager. No Android, I/O or credentials. */
public final class ReviewDispatch {
    private ReviewDispatch() {}
    public enum Operation { NONE, CREATE, POLL, CANCEL, LOCAL_CANCEL, PAUSE, UNKNOWN }

    public static boolean validRemote(String id) {
        return id != null && id.matches("resp_[A-Za-z0-9_-]{1,220}");
    }
    public static boolean claimable(String state, String remote, boolean cancelled) {
        return "READY".equals(state) && remote == null && !cancelled;
    }
    public static Operation decide(String state, String remote, boolean cancelled, boolean sourceAndConsent, boolean bound) {
        if (!("READY".equals(state) || "SENDING".equals(state) || "WAITING".equals(state) || "PAUSED".equals(state))) return Operation.NONE;
        if (remote != null) {
            if (!validRemote(remote)) return Operation.UNKNOWN;
            if (!bound) return Operation.PAUSE;
            if (!sourceAndConsent || cancelled) return Operation.CANCEL;
            return Operation.POLL;
        }
        if ("SENDING".equals(state)) return Operation.UNKNOWN;
        if (!bound || !sourceAndConsent || cancelled) return Operation.LOCAL_CANCEL;
        return claimable(state, null, false) ? Operation.CREATE : Operation.UNKNOWN;
    }
    public static boolean withinBudget(double quoteUSD, double approvedUSD) {
        return Double.isFinite(quoteUSD) && Double.isFinite(approvedUSD) &&
            quoteUSD > 0 && approvedUSD > 0 && quoteUSD <= approvedUSD;
    }
}
