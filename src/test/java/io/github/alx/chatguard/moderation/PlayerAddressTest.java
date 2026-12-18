package io.github.alx.chatguard.moderation;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class PlayerAddressTest {
    @Test
    public void acceptsOnlyNumericAddressesFromTheAllowedLoginField() {
        assertEquals("192.0.2.1", PlayerAddress.fromAllowedLogin("192.0.2.1"));
        assertEquals("192.0.2.1", PlayerAddress.fromAllowedLogin("/192.0.2.1"));
        assertEquals("2001:db8::1", PlayerAddress.fromAllowedLogin("[2001:db8::1]"));
        assertNull(PlayerAddress.fromAllowedLogin("Your name contains a blocked term."));
        assertNull(PlayerAddress.fromAllowedLogin("server.invalid"));
        assertNull(PlayerAddress.fromAllowedLogin("256.1.1.1"));
        assertNull(PlayerAddress.fromAllowedLogin("2001"));
        assertNull(PlayerAddress.fromAllowedLogin(null));
    }
}
