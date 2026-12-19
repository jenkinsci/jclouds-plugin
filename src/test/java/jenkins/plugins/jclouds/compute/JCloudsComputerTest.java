package jenkins.plugins.jclouds.compute;

import static jenkins.plugins.jclouds.compute.StubAgents.agent;
import static jenkins.plugins.jclouds.compute.StubAgents.awaitCondition;
import static jenkins.plugins.jclouds.compute.StubAgents.computer;
import static jenkins.plugins.jclouds.compute.StubAgents.createCloud;
import static jenkins.plugins.jclouds.compute.StubAgents.registered;
import static jenkins.plugins.jclouds.compute.StubAgents.status;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.Computer;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.slaves.Cloud;
import hudson.util.OneShotEvent;
import java.net.URL;
import java.util.concurrent.Future;
import jenkins.model.Jenkins;
import jenkins.plugins.jclouds.cli.Messages;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.WebResponse;
import org.jclouds.compute.domain.NodeMetadata;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Deleting jclouds agents.
 */
@WithJenkins
class JCloudsComputerTest {

    @Test
    void testDeletingNeedsCloudProvisionPermission(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent = agent(j, c).online();
        security(j);

        // Computer/Delete, which is enough for other agents, is not enough.
        assertThat(delete(j, "deleter", agent), equalTo(403));
        assertFalse(agent.isPendingDelete());
        assertThat(delete(j, "provisioner", agent), equalTo(200));
        assertTrue(agent.isPendingDelete());
    }

    @Test
    void testDeletingNeedsPost(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent = agent(j, c).online();
        security(j);

        final JenkinsRule.WebClient wc = j.createWebClient().login("provisioner");
        wc.setThrowExceptionOnFailingStatusCode(false);
        final int status = wc.loadWebResponse(new WebRequest(url(j, agent), HttpMethod.GET))
                .getStatusCode();

        assertThat(status, equalTo(405));
        assertFalse(agent.isPendingDelete());
    }

    @Test
    void testFirstDeleteMarksTheAgentAndSecondDeletesIt(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent = agent(j, c).online();
        security(j);

        // An idle agent: Back to the list of agents.
        assertThat(redirect(j, "provisioner", agent), equalTo(resolve(j.getURL(), "computer/")));
        assertTrue(agent.isPendingDelete());
        assertThat(computer(agent).getNode().getTemporaryOfflineCause(), notNullValue());
        assertThat(computer(agent).getOfflineCauseReason(), equalTo(Messages.DELETED_CAUSE()));
        assertThat(registered(j, agent), notNullValue());
        assertThat(status(c, agent), equalTo(NodeMetadata.Status.RUNNING));

        // JCloudsCleanupThread and JCloudsRetentionStrategy periodically delete idle agents pending delete,
        // too. If one of them comes first, the agent is already gone.
        assertThat(delete(j, "provisioner", agent), anyOf(equalTo(200), equalTo(404)));
        assertThat(registered(j, agent), nullValue());
        assertThat(status(c, agent), not(equalTo(NodeMetadata.Status.RUNNING)));
    }

    @Test
    void testDeletingABusyAgentIsPostponed(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent = agent(j, c).online();
        final OneShotEvent release = new OneShotEvent();
        final FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedNode(agent);
        p.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws InterruptedException {
                release.block();
                return true;
            }
        });
        final Future<FreeStyleBuild> build = p.scheduleBuild2(0);
        awaitCondition(() -> !computer(agent).isIdle(), "build running on the agent");

        // Even clicking "Delete agent" a second time does not kill a busy agent. Both times, the agent's page
        // shows that it will be removed after its build.
        security(j);
        final URL page = resolve(j.getURL(), "computer/" + agent.getNodeName() + "/");
        assertThat(redirect(j, "provisioner", agent), equalTo(page));
        assertThat(computer(agent).getOfflineCauseReason(), equalTo(Messages.DELETED_WHEN_IDLE_CAUSE()));
        assertThat(
                j.createWebClient()
                        .login("provisioner")
                        .goTo("computer/" + agent.getNodeName() + "/")
                        .asNormalizedText(),
                containsString(Messages.DELETED_WHEN_IDLE_CAUSE()));
        assertThat(redirect(j, "provisioner", agent), equalTo(page));
        assertThat(computer(agent).getOfflineCauseReason(), equalTo(Messages.DELETED_WHEN_IDLE_CAUSE()));
        computer(agent).deleteSlave();

        assertTrue(agent.isPendingDelete());
        assertThat(registered(j, agent), notNullValue());
        assertThat(status(c, agent), equalTo(NodeMetadata.Status.RUNNING));

        release.signal();
        j.assertBuildStatusSuccess(build);
        awaitCondition(() -> computer(agent).isIdle(), "agent idle");
        computer(agent).deleteSlave();
        assertThat(registered(j, agent), nullValue());
        assertThat(status(c, agent), not(equalTo(NodeMetadata.Status.RUNNING)));
    }

    private static void security(JenkinsRule j) {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Computer.DELETE)
                .everywhere()
                .to("deleter")
                .grant(Jenkins.READ, Cloud.PROVISION)
                .everywhere()
                .to("provisioner"));
    }

    private static URL url(JenkinsRule j, JCloudsSlave agent) throws Exception {
        return resolve(j.getURL(), "computer/" + agent.getNodeName() + "/doDelete");
    }

    /** Clicks "Delete agent" as the given user. */
    private static int delete(JenkinsRule j, String user, JCloudsSlave agent) throws Exception {
        final int status = click(j, user, agent).getStatusCode();
        return 302 == status ? 200 : status;
    }

    /** Clicks "Delete agent" as the given user, and returns where it redirects to. */
    private static URL redirect(JenkinsRule j, String user, JCloudsSlave agent) throws Exception {
        final WebResponse rsp = click(j, user, agent);
        assertThat(rsp.getStatusCode(), equalTo(302));
        return resolve(url(j, agent), rsp.getResponseHeaderValue("Location"));
    }

    private static WebResponse click(JenkinsRule j, String user, JCloudsSlave agent) throws Exception {
        final JenkinsRule.WebClient wc = j.createWebClient().login(user);
        wc.setThrowExceptionOnFailingStatusCode(false);
        // Not following the redirect, so its target can be checked.
        wc.getOptions().setRedirectEnabled(false);
        return wc.loadWebResponse(wc.addCrumb(new WebRequest(url(j, agent), HttpMethod.POST)));
    }

    private static URL resolve(URL base, String path) throws Exception {
        return base.toURI().resolve(path).toURL();
    }
}
