package ua.kpi.comsys.vthreads;

/** The response from one risk agency; responses are checked by the engine. */
public record RiskScore(String agencyName, int score, boolean isBlacklisted) { }
