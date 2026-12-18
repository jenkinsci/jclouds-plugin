package jenkins.plugins.jclouds.compute;

import static jenkins.plugins.jclouds.compute.JCloudsLauncher.getConnectionAddress;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import org.jclouds.compute.domain.NodeMetadata;
import org.jclouds.compute.domain.NodeMetadataBuilder;
import org.junit.jupiter.api.Test;

/**
 * Selection of the address used to connect to an agent, see {@link JCloudsLauncher#getConnectionAddress}.
 */
class ConnectionAddressTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final PrintStream logger = new PrintStream(out, true, StandardCharsets.UTF_8);

    @Test
    void testPublicAddressIsPreferred() {
        assertThat(select(List.of("1.2.3.4", "1.2.3.5"), List.of("10.0.0.5"), null), equalTo("1.2.3.4"));
        assertThat(select(List.of("1.2.3.4"), List.of("10.0.0.5"), ""), equalTo("1.2.3.4"));
    }

    @Test
    void testPrivateAddressIsUsedWithoutPublicAddress() {
        assertThat(select(List.of(), List.of("10.0.0.5"), null), equalTo("10.0.0.5"));
        assertThat(log(), containsString("No public addresses found, so using private address."));
    }

    @Test
    void testEmptyAddressesAreIgnored() {
        assertThat(select(List.of(""), List.of("", "10.0.0.5"), null), equalTo("10.0.0.5"));
    }

    @Test
    void testNodeWithoutAddressIsReported() {
        final IllegalStateException x =
                assertThrows(IllegalStateException.class, () -> select(List.of(), List.of(""), null));
        assertThat(x.getMessage(), equalTo("Node node-1 has no IP address (yet)"));
        assertThrows(IllegalStateException.class, () -> select(List.of(), List.of(), "10.0.0.0/8"));
    }

    @Test
    void testPreferredAddressSelectsAMatchingAddress() {
        assertThat(
                select(List.of("1.2.3.4"), List.of("10.0.0.5", "192.168.1.7"), "192.168.1.0/24"),
                equalTo("192.168.1.7"));
        assertThat(select(List.of("1.2.3.4"), List.of("10.0.0.5"), "10.0.0.5/32"), equalTo("10.0.0.5"));
    }

    @Test
    void testPublicAddressesAreMatchedFirst() {
        assertThat(select(List.of("10.1.0.1"), List.of("10.0.0.5"), "10.0.0.0/8"), equalTo("10.1.0.1"));
    }

    @Test
    void testIpv6AddressesCanBePreferred() {
        assertThat(select(List.of("1.2.3.4"), List.of("fd00::5"), "fd00::/8"), equalTo("fd00::5"));
        assertThat(select(List.of("2001:db8::1"), List.of("10.0.0.5"), "10.0.0.0/8"), equalTo("10.0.0.5"));
    }

    @Test
    void testSimpleSelectionIfNothingMatches() {
        assertThat(select(List.of("1.2.3.4"), List.of("10.0.0.5"), "192.168.1.0/24"), equalTo("1.2.3.4"));
        assertThat(log(), containsString("Unable to match any address against 192.168.1.0/24"));
    }

    @Test
    void testHostNamesDoNotStopTheMatching() {
        assertThat(select(List.of("host.example.com"), List.of("10.0.0.5"), "10.0.0.0/8"), equalTo("10.0.0.5"));
    }

    @Test
    void testInvalidPreferredAddressFallsBackToSimpleSelection() {
        assertThat(select(List.of("1.2.3.4"), List.of("10.0.0.5"), "10.0.0.5"), equalTo("1.2.3.4"));
        assertThat(log(), containsString("Invalid preferred address 10.0.0.5"));
        assertThat(select(List.of("1.2.3.4"), List.of("10.0.0.5"), "foo"), equalTo("1.2.3.4"));
    }

    @Test
    void testWorksWithoutLogger() {
        assertThat(getConnectionAddress(node(List.of(), List.of("10.0.0.5")), null, "foo"), equalTo("10.0.0.5"));
    }

    private String select(List<String> publicAddresses, List<String> privateAddresses, String preferred) {
        return getConnectionAddress(node(publicAddresses, privateAddresses), logger, preferred);
    }

    private String log() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private static NodeMetadata node(List<String> publicAddresses, List<String> privateAddresses) {
        // Keep the order.
        return new NodeMetadataBuilder()
                .id("1")
                .name("node-1")
                .status(NodeMetadata.Status.RUNNING)
                .publicAddresses(new LinkedHashSet<>(publicAddresses))
                .privateAddresses(new LinkedHashSet<>(privateAddresses))
                .build();
    }
}
