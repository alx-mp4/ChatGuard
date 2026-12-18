package io.github.alx.chatguard.moderation;

import org.bukkit.entity.Player;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/** Address sources differ before and after the CB1060 network handler is attached. */
final class PlayerAddress {
    private static final Pattern IPV4 = Pattern.compile("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:.]+");

    private PlayerAddress() {
    }

    static String connected(Player player) {
        InetSocketAddress socket = player.getAddress();
        return socket == null || socket.getAddress() == null ? null : socket.getAddress().getHostAddress();
    }

    static String fromAllowedLogin(String message) {
        if (message == null || message.length() > 80) {
            return null;
        }
        String host = message.trim();
        if (host.startsWith("/")) {
            host = host.substring(1);
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (IPV4.matcher(host).matches()) {
            for (String octet : host.split("\\.")) {
                if (Integer.parseInt(octet) > 255) {
                    return null;
                }
            }
            return host;
        }
        // Keep the original spelling, including compressed and IPv4-mapped addresses.
        return parseIpv6Literal(host) == null ? null : host;
    }

    private static InetAddress parseIpv6Literal(String host) {
        // Only numeric literals containing a colon may reach getByName, avoiding DNS.
        if (host.indexOf(':') < 0 || !IPV6.matcher(host).matches()) {
            return null;
        }
        try {
            return InetAddress.getByName(host);
        } catch (UnknownHostException malformed) {
            return null;
        }
    }
}
