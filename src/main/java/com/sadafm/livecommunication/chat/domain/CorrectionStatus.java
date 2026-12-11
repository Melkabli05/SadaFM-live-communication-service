package com.sadafm.livecommunication.chat.domain;

/**
 * Where a suggested correction stands with the person whose message it corrects. A correction starts {@code PENDING}; only that person can
 * move it to {@code ACCEPTED} or {@code DISMISSED}, and once moved it stays there. Corrections posted before this existed carry no status
 * in Redis and are read as {@code PENDING}.
 */
public enum CorrectionStatus {
    PENDING,
    ACCEPTED,
    DISMISSED
}
