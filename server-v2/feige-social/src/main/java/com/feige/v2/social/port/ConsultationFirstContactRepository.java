package com.feige.v2.social.port;

import java.time.LocalDate;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/** One current business day of first-contact usage for a buyer in a school. */
public interface ConsultationFirstContactRepository {

    /** Acquire this buyer's lock before acquiring any conversation locks. */
    void lockBuyer(long tenantId, PublicId buyerId, LocalDate day);

    /** Reserve one successful first send under the buyer lock, or return the exhausted bucket's date. */
    Optional<LocalDate> reserve(long tenantId, PublicId buyerId, LocalDate day, int limit);
}
