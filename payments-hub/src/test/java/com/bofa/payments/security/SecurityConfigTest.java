package com.bofa.payments.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Collections;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityConfigTest {

    @Test
    void emptyUserDirectoryStopsStartUp() {
        assertThrows(IllegalStateException.class,
                () -> config(new UserDirectoryProperties(), "platform").userDetailsService());
    }

    @Test
    void plainTextPasswordsAreRefused() {
        String value = UUID.randomUUID().toString();
        for (String stored : new String[] {"{noop}" + value, value}) {
            for (String profile : new String[] {"local", "platform"}) {
                IllegalStateException e = assertThrows(IllegalStateException.class,
                        () -> config(directory(stored, null), profile).userDetailsService());
                assertFalse(e.getMessage().contains(value), "the message must not echo the password");
            }
        }
    }

    @Test
    void hashedPasswordsAreAccepted() {
        String hash = "{bcrypt}" + new BCryptPasswordEncoder(4).encode(UUID.randomUUID().toString());
        UserDetails user = config(directory(hash, null), "platform").userDetailsService()
                .loadUserByUsername("teller01");
        assertEquals(hash, user.getPassword());
    }

    @Test
    void localPasswordIsHashedAndOnlyHonouredInTheLocalProfile() {
        String value = UUID.randomUUID().toString();
        SecurityConfig local = config(directory(null, value), "local");
        String stored = local.userDetailsService().loadUserByUsername("teller01").getPassword();
        assertTrue(stored.startsWith("{bcrypt}"), "stored as a hash");
        assertTrue(local.passwordEncoder().matches(value, stored));

        assertThrows(IllegalStateException.class,
                () -> config(directory(null, value), "platform").userDetailsService());
        assertThrows(IllegalStateException.class,
                () -> config(directory(null, null), "local").userDetailsService());
    }

    private static SecurityConfig config(UserDirectoryProperties directory, String profile) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profile);
        return new SecurityConfig(directory, env);
    }

    private static UserDirectoryProperties directory(String password, String localPassword) {
        UserDirectoryProperties.Entry entry = new UserDirectoryProperties.Entry();
        entry.setUsername("teller01");
        entry.setRole("TELLER");
        entry.setPassword(password);
        UserDirectoryProperties directory = new UserDirectoryProperties();
        directory.setUsers(Collections.singletonList(entry));
        directory.setLocalPassword(localPassword);
        return directory;
    }
}
