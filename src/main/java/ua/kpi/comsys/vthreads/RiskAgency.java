package ua.kpi.comsys.vthreads;

/** An interruptible, blocking external risk assessment. */
@FunctionalInterface
public interface RiskAgency {
    RiskScore assess(CreditRequest request) throws InterruptedException;
}
