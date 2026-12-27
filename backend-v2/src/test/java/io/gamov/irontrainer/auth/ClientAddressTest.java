package io.gamov.irontrainer.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ClientAddressTest {

    private static final String SOCKET = "10.0.0.1";

    @Test
    void usesTheHeaderWhenPresent() {
        assertEquals("203.0.113.7", ClientAddress.resolve(List.of(" 203.0.113.7 "), SOCKET));
    }

    @Test
    void usesTheEntryTheNearestProxyAdded() {
        assertEquals("203.0.113.7",
                ClientAddress.resolve(List.of("198.51.100.1, 198.51.100.2, 203.0.113.7"), SOCKET));
        assertEquals("203.0.113.7",
                ClientAddress.resolve(List.of("198.51.100.1", "203.0.113.7"), SOCKET));
    }

    @Test
    void usesTheSocketAddressWithoutAHeader() {
        assertEquals(SOCKET, ClientAddress.resolve(List.of(), SOCKET));
        assertEquals("unknown", ClientAddress.resolve(List.of(), null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "example.com", "203.0.113.7,", "999.1.1.1", "1:2", "fe80::1::2"})
    void usesTheSocketAddressWhenTheHeaderIsNotAnAddress(String value) {
        assertEquals(SOCKET, ClientAddress.resolve(List.of(value), SOCKET));
    }

    @Test
    void groupsIpv6ByNetwork() {
        String first = ClientAddress.resolve(List.of("2001:db8:1:2::1"), SOCKET);
        assertEquals("2001:db8:1:2:0:0:0:0/64", first);
        assertEquals(first, ClientAddress.resolve(List.of("2001:DB8:1:2:ffff::9"), SOCKET));
        assertEquals("2001:db8:1:3:0:0:0:0/64",
                ClientAddress.resolve(List.of("2001:db8:1:3::1"), SOCKET));
        assertEquals("fe80:0:0:0:0:0:0:0/64", ClientAddress.resolve(List.of(), "fe80::1%en0"));
    }

    @Test
    void treatsMappedIpv4AsIpv4() {
        assertEquals("203.0.113.7", ClientAddress.resolve(List.of("::ffff:203.0.113.7"), SOCKET));
    }
}
