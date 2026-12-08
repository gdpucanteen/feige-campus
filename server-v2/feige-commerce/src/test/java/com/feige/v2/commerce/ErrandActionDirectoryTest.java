package com.feige.v2.commerce;

import com.feige.v2.contracts.access.BusinessAction;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ErrandActionDirectoryTest {

    @Test
    void implementedErrandActionsAreAvailableForSchoolConfiguration() {
        assertThat(BusinessAction.ERRAND_POOL_READ.wiring).isEqualTo(BusinessAction.Wiring.CONFIGURABLE);
        assertThat(BusinessAction.ERRAND_SEARCH.wiring).isEqualTo(BusinessAction.Wiring.CONFIGURABLE);
        assertThat(BusinessAction.ERRAND_QUOTE.wiring).isEqualTo(BusinessAction.Wiring.CONFIGURABLE);
        assertThat(BusinessAction.ERRAND_RIDER_APPLY.wiring).isEqualTo(BusinessAction.Wiring.CONFIGURABLE);
        assertThat(BusinessAction.ERRAND_RIDER_TRAINING_READ.wiring)
                .isEqualTo(BusinessAction.Wiring.CONFIGURABLE);
        assertThat(BusinessAction.ERRAND_RIDER_TRAINING_SUBMIT.wiring)
                .isEqualTo(BusinessAction.Wiring.CONFIGURABLE);
        assertThat(BusinessAction.ERRAND_HANDOFF_OFFER.wiring).isEqualTo(BusinessAction.Wiring.CONFIGURABLE);
        assertThat(BusinessAction.ERRAND_HANDOFF_ACCEPT.wiring).isEqualTo(BusinessAction.Wiring.CONFIGURABLE);
        assertThat(BusinessAction.ERRAND_RATING_CREATE.wiring).isEqualTo(BusinessAction.Wiring.CONFIGURABLE);
        assertThat(BusinessAction.ERRAND_PUBLIC_DETAIL_READ.wiring).isEqualTo(BusinessAction.Wiring.UNAVAILABLE);
    }
}
