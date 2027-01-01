package gr.hua.dit.streetfoodgo.exceptions;

public class ExternalServiceException extends RuntimeException {

    public enum FailureType {
        TIMEOUT,
        UNAVAILABLE,
        SERVER_ERROR,
        AUTH_ERROR,
        INVALID_RESPONSE
    }

    private final FailureType failureType;
    private final boolean uncertainOutcome;

    public ExternalServiceException(String message,
                                    FailureType failureType,
                                    boolean uncertainOutcome,
                                    Throwable cause) {
        super(message, cause);
        this.failureType = failureType;
        this.uncertainOutcome = uncertainOutcome;
    }

    public ExternalServiceException(String message,
                                    FailureType failureType,
                                    boolean uncertainOutcome) {
        super(message);
        this.failureType = failureType;
        this.uncertainOutcome = uncertainOutcome;
    }

    public FailureType getFailureType() {
        return failureType;
    }

    public boolean isUncertainOutcome() {
        return uncertainOutcome;
    }
}