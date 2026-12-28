package io.gamov.irontrainer.auth;

import io.quarkus.runtime.StartupEvent;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.net.SocketAddress;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/** Identifies the connecting client for attempt limits (ADR 0080). A forwarded header
 * is read only when the deployment names one; otherwise the socket address counts. */
@ApplicationScoped
public class ClientAddress {

    private static final Logger LOG = Logger.getLogger(ClientAddress.class);

    /** Railway's edge sets this to the client's remote address on every request. */
    private static final String RAILWAY_HEADER = "X-Real-IP";
    private static final int IPV6_NETWORK_BYTES = 8;
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:.]*:[0-9a-fA-F:.]*");

    private final Optional<String> header;

    ClientAddress(@ConfigProperty(name = "irontrainer.client-ip-header") Optional<String> configured,
                  @ConfigProperty(name = "irontrainer.railway-environment") Optional<String> railway) {
        this.header = configured.map(String::strip).filter(s -> !s.isEmpty())
                .or(() -> railway.filter(s -> !s.isBlank()).map(s -> RAILWAY_HEADER));
    }

    void logSource(@Observes StartupEvent event) {
        LOG.infof("Attempt limits identify clients by %s.",
                header.map(h -> "the " + h + " header").orElse("socket address"));
    }

    public String of(HttpServerRequest request) {
        SocketAddress socket = request.remoteAddress();
        List<String> values = header.map(h -> request.headers().getAll(h)).orElse(List.of());
        return resolve(values, socket == null ? null : socket.hostAddress());
    }

    /** The last header entry is the one the nearest proxy wrote. Anything that is not
     * an address falls back to the socket. */
    static String resolve(List<String> headerValues, String socketAddress) {
        if (!headerValues.isEmpty()) {
            String[] entries = headerValues.getLast().split(",", -1);
            Optional<String> fromHeader = network(entries[entries.length - 1]);
            if (fromHeader.isPresent()) {
                return fromHeader.get();
            }
        }
        return network(socketAddress).orElse("unknown");
    }

    /** IPv6 is grouped by /64, the block a single connection is normally given. */
    private static Optional<String> network(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String address = raw.strip().split("%", 2)[0];
        // Checked first so that getByName only parses and never does a DNS lookup.
        if (!IPV4.matcher(address).matches() && !IPV6.matcher(address).matches()) {
            return Optional.empty();
        }
        try {
            InetAddress parsed = InetAddress.getByName(address);
            if (!(parsed instanceof Inet6Address)) {
                return Optional.of(parsed.getHostAddress());
            }
            byte[] bytes = parsed.getAddress();
            Arrays.fill(bytes, IPV6_NETWORK_BYTES, bytes.length, (byte) 0);
            return Optional.of(InetAddress.getByAddress(bytes).getHostAddress() + "/64");
        } catch (UnknownHostException e) {
            return Optional.empty();
        }
    }
}
