package ua.kpi.comsys.vthreads;

/** A provider failure or interrupted assessment; no partial decision is issued. */
public class ScoringException extends RuntimeException {
    public ScoringException(String message) {
        super(message);
    }

    public ScoringException(String message, Throwable cause) {
        super(message, cause);
    }
}
