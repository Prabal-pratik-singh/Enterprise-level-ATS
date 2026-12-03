package com.ats.candidate;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Live profile pushes go to the account's own open pages — never to anybody else's. */
class ProfileSseHubTest {

    private final ProfileSseHub hub = new ProfileSseHub();
    private final UUID sneha = UUID.randomUUID();
    private final UUID ravi = UUID.randomUUID();

    @Test
    void aPushReachesOnlyThatAccountsPages() {
        hub.register(sneha);
        hub.register(sneha);   // two tabs

        assertThat(hub.watched(sneha)).isTrue();
        assertThat(hub.watched(ravi)).isFalse();
        assertThat(hub.push(sneha, "her profile")).isEqualTo(2);
        assertThat(hub.push(ravi, "his profile")).isZero();
    }

    @Test
    void applicationUpdatesAlsoReachOnlyThatAccountsPages() {
        assertThat(hub.anyoneWatching()).isFalse();
        hub.register(sneha);

        assertThat(hub.anyoneWatching()).isTrue();
        assertThat(hub.push(sneha, "application", Map.of("status", "IN_REVIEW"))).isEqualTo(1);
        assertThat(hub.push(ravi, "application", Map.of("status", "IN_REVIEW"))).isZero();
    }
}
