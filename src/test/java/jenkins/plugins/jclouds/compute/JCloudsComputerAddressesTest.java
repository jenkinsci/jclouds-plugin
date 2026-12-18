package jenkins.plugins.jclouds.compute;

import static jenkins.plugins.jclouds.compute.StubAgents.agent;
import static jenkins.plugins.jclouds.compute.StubAgents.createCloud;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

import java.util.LinkedHashSet;
import java.util.List;
import org.jclouds.compute.domain.NodeMetadata;
import org.jclouds.compute.domain.NodeMetadataBuilder;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The addresses shown on the page of a jclouds agent.
 */
@WithJenkins
class JCloudsComputerAddressesTest {

    @Test
    void testConnectionAddressIsMarked(JenkinsRule j) throws Exception {
        final JCloudsComputer c = computer(j, List.of("1.2.3.4", "1.2.3.5"), List.of("10.0.0.1"), null);

        assertThat(c.getPublicIpAddressHeader(), equalTo("Public IP-Addresses"));
        assertThat(c.getPublicIpAddresses(), equalTo("<b>1.2.3.4</b> 1.2.3.5"));
        assertThat(c.getPrivateIpAddressHeader(), equalTo("Private IP-Address"));
        assertThat(c.getPrivateIpAddresses(), equalTo("10.0.0.1"));
    }

    @Test
    void testOnlyTheConnectionAddressItselfIsMarked(JenkinsRule j) throws Exception {
        final JCloudsComputer c = computer(j, List.of(), List.of("10.0.0.1", "10.0.0.10"), "10.0.0.0/8");

        assertThat(c.getPrivateIpAddresses(), equalTo("<b>10.0.0.1</b> 10.0.0.10"));
        assertThat(c.getPublicIpAddresses(), equalTo("None"));
    }

    @Test
    void testAddressesAreEscaped(JenkinsRule j) throws Exception {
        final JCloudsComputer c = computer(j, List.of("1.2.3.4", "<i>x</i>"), List.of(), null);

        assertThat(c.getPublicIpAddresses(), equalTo("<b>1.2.3.4</b> &lt;i&gt;x&lt;/i&gt;"));
        final String page =
                j.createWebClient().goTo(c.getUrl()).getWebResponse().getContentAsString();
        assertThat(page, containsString("<b>1.2.3.4</b> &lt;i&gt;x&lt;/i&gt;"));
        assertThat(page, not(containsString("<i>x</i>")));
    }

    @Test
    void testAgentWithoutAddresses(JenkinsRule j) throws Exception {
        final JCloudsComputer c = computer(j, List.of(), List.of(), null);

        assertThat(c.getPublicIpAddresses(), equalTo("None"));
        assertThat(c.getPrivateIpAddresses(), equalTo("None"));
        j.createWebClient().goTo(c.getUrl());
    }

    private static JCloudsComputer computer(
            JenkinsRule j, List<String> publicAddresses, List<String> privateAddresses, String preferred)
            throws Exception {
        final JCloudsCloud cloud = createCloud(j, 30, 0);
        final JCloudsSlave a = agent(j, cloud)
                .metadata(md -> withAddresses(md, publicAddresses, privateAddresses))
                .preferredAddress(preferred)
                .add();
        return StubAgents.computer(a);
    }

    private static NodeMetadata withAddresses(
            NodeMetadata md, List<String> publicAddresses, List<String> privateAddresses) {
        return NodeMetadataBuilder.fromNodeMetadata(md)
                .publicAddresses(new LinkedHashSet<>(publicAddresses))
                .privateAddresses(new LinkedHashSet<>(privateAddresses))
                .build();
    }
}
