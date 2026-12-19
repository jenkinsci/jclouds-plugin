package jenkins.plugins.jclouds.compute.internal;

import static com.google.common.collect.Iterables.getOnlyElement;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.UUID;
import jenkins.plugins.jclouds.compute.JCloudsCloud;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.jclouds.compute.domain.NodeMetadata;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * {@link RunningNode} describes a supplemental node of a build, also after it was serialized.
 */
@WithJenkins
class RunningNodeTest {

    private static final String CLOUD = "runningnodecloud";

    @Test
    void testTheAddressSurvivesSerialization(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j);
        final NodeMetadata md = createNode(c);
        final RunningNode rn =
                new RunningNode(CLOUD, "notemplate", false, JCloudsNodeMetadata.fromNodeMetadata(md, ""));

        final RunningNode copy = roundtrip(rn);
        c.getCompute().destroyNode(md.getId());

        assertThat(copy.getNodeId(), equalTo(md.getId()));
        assertThat(copy.getNodeName(), equalTo(md.getName()));
        assertThat(copy.getHostName(), equalTo(md.getHostname()));
        assertThat(copy.getCloudName(), equalTo(CLOUD));
        assertThat(copy.getTemplateName(), equalTo("notemplate"));
        assertThat(copy.getNodeInstanceAddress(null), equalTo(getOnlyElement(md.getPublicAddresses())));
    }

    @Test
    void testAVanishedInstanceKeepsItsLastAddress(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j);
        final NodeMetadata md = createNode(c);
        final RunningNode rn =
                new RunningNode(CLOUD, "notemplate", false, JCloudsNodeMetadata.fromNodeMetadata(md, ""));
        final String address = rn.getNodeInstanceAddress(null);
        assertThat(address, notNullValue());

        c.getCompute().destroyNode(md.getId());
        awaitRemoved(c, md.getId());

        assertThat(rn.getNodeInstanceAddress(null), equalTo(address));
    }

    @Test
    void testWithoutNodeOrCloudThereIsNoAddress(JenkinsRule j) throws Exception {
        assertThat(new RunningNode(CLOUD, "tpl", true, null).getNodeInstanceAddress(null), nullValue());
        assertThat(roundtrip(new RunningNode(CLOUD, "tpl", true, null)).getShouldSuspend(), equalTo(true));

        final JCloudsCloud c = createCloud(j);
        final NodeMetadata md = createNode(c);
        final RunningNode rn =
                new RunningNode("nosuchcloud", "tpl", false, JCloudsNodeMetadata.fromNodeMetadata(md, ""));
        assertThat(rn.getNodeInstanceAddress(null), nullValue());
        assertThat(roundtrip(rn).getNodeInstanceAddress(null), nullValue());
    }

    private static RunningNode roundtrip(RunningNode rn) throws Exception {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(rn);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (RunningNode) in.readObject();
        }
    }

    private static void awaitRemoved(JCloudsCloud c, String id) throws InterruptedException {
        for (int i = 0; i < 100 && null != c.getCompute().getNodeMetadata(id); i++) {
            Thread.sleep(100);
        }
        assertThat(c.getCompute().getNodeMetadata(id), nullValue());
    }

    private static NodeMetadata createNode(JCloudsCloud c) throws Exception {
        return getOnlyElement(c.getCompute().createNodesInGroup("runningnode", 1));
    }

    /** A stub cloud with a fresh identity. */
    private static JCloudsCloud createCloud(JenkinsRule j) throws Exception {
        final String cid = CredentialsHelper.storeCredentials(new UsernamePasswordCredentialsImpl(
                CredentialsScope.SYSTEM, null, "stub", "identity-" + UUID.randomUUID(), "credential"));
        final JCloudsCloud c = new JCloudsCloud(
                CLOUD,
                "stub",
                cid,
                null,
                null,
                10,
                30,
                0,
                600 * 1000,
                600 * 1000,
                null,
                "pfx",
                true,
                new ArrayList<>());
        j.jenkins.clouds.add(c);
        return c;
    }
}
