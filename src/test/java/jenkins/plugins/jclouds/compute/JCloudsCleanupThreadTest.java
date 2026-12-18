package jenkins.plugins.jclouds.compute;

import static jenkins.plugins.jclouds.compute.StubAgents.agent;
import static jenkins.plugins.jclouds.compute.StubAgents.awaitCondition;
import static jenkins.plugins.jclouds.compute.StubAgents.computer;
import static jenkins.plugins.jclouds.compute.StubAgents.createCloud;
import static jenkins.plugins.jclouds.compute.StubAgents.registered;
import static jenkins.plugins.jclouds.compute.StubAgents.status;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import hudson.ExtensionList;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.TaskListener;
import hudson.util.OneShotEvent;
import java.util.concurrent.Future;
import org.jclouds.compute.domain.NodeMetadata;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * {@link JCloudsCleanupThread} terminates the instances of agents pending delete and removes the agents.
 */
@WithJenkins
class JCloudsCleanupThreadTest {

    @Test
    void testOnlyAgentsPendingDeleteAreRemoved(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave doomed = agent(j, c).online();
        final JCloudsSlave kept = agent(j, c).online();
        doomed.setPendingDelete(true);

        cleanup();

        assertThat(registered(j, doomed), nullValue());
        assertThat(status(c, doomed), not(equalTo(NodeMetadata.Status.RUNNING)));
        assertThat(registered(j, kept), notNullValue());
        assertThat(status(c, kept), equalTo(NodeMetadata.Status.RUNNING));
    }

    @Test
    void testInstanceIsSuspendedWithStopOnTerminate(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent = agent(j, c).stopOnTerminate().online();
        agent.setPendingDelete(true);

        cleanup();

        assertThat(registered(j, agent), nullValue());
        assertThat(status(c, agent), equalTo(NodeMetadata.Status.SUSPENDED));
    }

    @Test
    void testOfflineAgentPendingDeleteIsRemoved(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent =
                agent(j, c).launcher(new StubAgents.FailingLauncher()).add();
        agent.setPendingDelete(true);

        cleanup();

        assertThat(registered(j, agent), nullValue());
        assertThat(status(c, agent), not(equalTo(NodeMetadata.Status.RUNNING)));
    }

    @Test
    void testBusyAgentPendingDeleteIsKeptUntilItsBuildHasFinished(JenkinsRule j) throws Exception {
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
        agent.setPendingDelete(true);

        cleanup();

        // The build is still running on the agent, whose instance must not be gone.
        assertThat(registered(j, agent), notNullValue());
        assertThat(status(c, agent), equalTo(NodeMetadata.Status.RUNNING));
        release.signal();
        j.assertBuildStatusSuccess(build);
        awaitCondition(() -> computer(agent).isIdle(), "agent idle");

        cleanup();

        assertThat(registered(j, agent), nullValue());
        assertThat(status(c, agent), not(equalTo(NodeMetadata.Status.RUNNING)));
    }

    private static void cleanup() {
        ExtensionList.lookupSingleton(JCloudsCleanupThread.class).execute(TaskListener.NULL);
    }
}
