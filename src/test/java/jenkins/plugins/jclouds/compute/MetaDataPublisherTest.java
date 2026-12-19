package jenkins.plugins.jclouds.compute;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasItem;

import java.util.HashMap;
import java.util.logging.Level;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Publishing metadata to instances with {@link MetaDataPublisher}. Only some providers support it;
 * the stub provider is not one of them.
 */
@WithJenkins
class MetaDataPublisherTest {

    private final LogRecorder logging =
            new LogRecorder().record(MetaDataPublisher.class, Level.INFO).capture(10);

    @Test
    void testUnsupportedProviderIsLogged(JenkinsRule j) throws Exception {
        TestHelper.createTestCloud(j, "ec2cloud");
        final JCloudsCloud c = JCloudsCloud.getByName("ec2cloud");

        new MetaDataPublisher(c).publish("no-such-instance", "Publishing", new HashMap<>());

        assertThat(
                logging.getMessages(),
                hasItem("Updating custom metadata not implemented for cloud ec2cloud (provider: aws-ec2)."));
    }
}
