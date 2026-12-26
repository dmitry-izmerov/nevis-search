package io.nevis.search.inference;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SummaryGuardTest {
    private final SummaryGuard guard = new SummaryGuard(new SummaryProperties(60, 500));

    @Test
    void appliesWordAndCharacterLimitsIndependently() {
        assertThat(guard.fits("word ".repeat(60))).isTrue();
        assertThat(guard.fits("word ".repeat(61))).isFalse();
        assertThat(guard.fits("word\u00a0".repeat(61))).isFalse();
        assertThat(guard.fits("x".repeat(500))).isTrue();
        assertThat(guard.fits("x".repeat(501))).isFalse();
    }

    @Test
    void neverSelectsAnAuthorizationWithoutItsRevocation() {
        String start = "Morgan may transfer GBP 600. ";
        String end = "Please file this notice. Branch reference ABC.";
        String revoke = "This authorization is revoked immediately. ";
        assertThat(guard.fits(start + revoke + end)).isTrue();
        assertThat(guard.fits(start + revoke + "Administrative note. ".repeat(35) + end)).isFalse();
        assertThat(guard.fits(start + "This authorization is revoked " + "under any circumstances ".repeat(25)
                + "until further notice. " + end)).isFalse();
    }
}
