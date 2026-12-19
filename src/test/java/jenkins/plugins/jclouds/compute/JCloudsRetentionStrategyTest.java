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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.slaves.OfflineCause;
import hudson.util.OneShotEvent;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import org.jclouds.compute.domain.NodeMetadata;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * When {@link JCloudsRetentionStrategy} removes agents and terminates their instances.
 */
@WithJenkins
class JCloudsRetentionStrategyTest {

    private final JCloudsRetentionStrategy strategy = new JCloudsRetentionStrategy();

    @Test
    void testIdleAgentIsRemovedAfterItsRetentionTime(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent = onlineWithoutRetention(j, c);
        Thread.sleep(10);

        checkIfPresent(agent);

        assertThat(registered(j, agent), nullValue());
        assertThat(status(c, agent), not(equalTo(NodeMetadata.Status.RUNNING)));
    }

    /**
     * Runs the strategy's check, unless the agent is already gone: the periodic retention check
     * of Jenkins runs the same strategy and may remove an agent before the test does.
     */
    private void checkIfPresent(JCloudsSlave agent) {
        final JCloudsComputer c = computer(agent);
        if (null != c) {
            strategy.check(c);
        }
    }

    /**
     * An agent that is online and then has a retention time of 0. Setting it only after the
     * launch keeps the periodic retention check of Jenkins from deleting it while it connects.
     */
    private JCloudsSlave onlineWithoutRetention(JenkinsRule j, JCloudsCloud c) throws Exception {
        final JCloudsSlave agent =
                agent(j, c).retentionTime(60).retentionStrategy(strategy).online();
        agent.setOverrideRetentionTime(0);
        return agent;
    }

    @Test
    void testIdleAgentStaysWithinItsRetentionTime(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent =
                agent(j, c).retentionTime(60).retentionStrategy(strategy).online();

        strategy.check(computer(agent));

        assertThat(registered(j, agent), notNullValue());
        assertFalse(agent.isPendingDelete());
        assertThat(status(c, agent), equalTo(NodeMetadata.Status.RUNNING));
    }

    @Test
    void testCloudsRetentionTimeAppliesWithoutOverride(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 45, 0);
        final JCloudsSlave agent = agent(j, c).retentionStrategy(strategy).online();

        assertThat(computer(agent).getRetentionTime(), equalTo(45));
        agent.setOverrideRetentionTime(5);
        assertThat(computer(agent).getRetentionTime(), equalTo(5));
    }

    @Test
    void testCloudsRetentionTimeZeroMeansTheDefault(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 0, 0);
        final JCloudsSlave agent = agent(j, c).retentionStrategy(strategy).online();
        Thread.sleep(10);

        strategy.check(computer(agent));

        assertThat(
                computer(agent).getRetentionTime(),
                equalTo(CloudInstanceDefaults.DEFAULT_INSTANCE_RETENTION_TIME_IN_MINUTES));
        assertThat(registered(j, agent), notNullValue());
    }

    @Test
    void testAgentWithRetentionTimeMinusOneIsKept(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent =
                agent(j, c).retentionTime(-1).retentionStrategy(strategy).online();
        Thread.sleep(10);

        strategy.check(computer(agent));

        assertThat(registered(j, agent), notNullValue());
        assertThat(status(c, agent), equalTo(NodeMetadata.Status.RUNNING));
    }

    @Test
    void testAgentIsRemovedWhenItsErrorRetentionTimeAfterAFailedLaunchHasExpired(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent = failedAgent(j, c, 60);
        Thread.sleep(10);

        strategy.check(computer(agent));

        assertThat(registered(j, agent), nullValue());
        assertThat(status(c, agent), not(equalTo(NodeMetadata.Status.RUNNING)));
    }

    @Test
    void testAgentIsKeptAfterAFailedLaunchWithErrorRetentionTimeMinusOne(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, -1);
        // The retention time for idle agents does not apply after a failed launch.
        final JCloudsSlave agent = failedAgent(j, c, 0);
        Thread.sleep(10);

        strategy.check(computer(agent));

        assertThat(registered(j, agent), notNullValue());
        assertThat(status(c, agent), equalTo(NodeMetadata.Status.RUNNING));
    }

    @Test
    void testBusyAgentIsKeptUntilItIsIdle(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent =
                agent(j, c).retentionTime(60).retentionStrategy(strategy).online();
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
        // Only now, so that the periodic retention check of Jenkins cannot remove the idle agent before.
        agent.setOverrideRetentionTime(0);
        Thread.sleep(10);

        strategy.check(computer(agent));
        assertThat(registered(j, agent), notNullValue());
        assertFalse(agent.isPendingDelete());

        release.signal();
        j.assertBuildStatusSuccess(build);
        awaitCondition(() -> null == computer(agent) || computer(agent).isIdle(), "agent idle");
        Thread.sleep(10);
        checkIfPresent(agent);
        assertThat(registered(j, agent), nullValue());
    }

    @Test
    void testBusyAgentPendingDeleteIsNotDisconnected(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent =
                agent(j, c).retentionTime(60).retentionStrategy(strategy).online();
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

        strategy.check(computer(agent));

        assertTrue(computer(agent).isOnline());
        assertThat(registered(j, agent), notNullValue());
        release.signal();
        j.assertBuildStatusSuccess(build);
        awaitCondition(() -> null == computer(agent) || computer(agent).isIdle(), "agent idle");
        checkIfPresent(agent);
        assertThat(registered(j, agent), nullValue());
    }

    @Test
    void testAgentWaitingForPhoneHomeIsKept(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent = agent(j, c)
                .retentionTime(0)
                .waitPhoneHome()
                .retentionStrategy(strategy)
                .online();
        Thread.sleep(10);

        strategy.check(computer(agent));

        assertThat(registered(j, agent), notNullValue());
        assertThat(status(c, agent), equalTo(NodeMetadata.Status.RUNNING));
    }

    @Test
    void testAgentPendingDeleteIsRemovedRightAway(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsSlave agent =
                agent(j, c).retentionTime(60).retentionStrategy(strategy).online();
        agent.setPendingDelete(true);

        strategy.check(computer(agent));

        assertThat(registered(j, agent), nullValue());
        assertThat(status(c, agent), not(equalTo(NodeMetadata.Status.RUNNING)));
    }

    /** An agent, whose launch has failed. */
    private JCloudsSlave failedAgent(JenkinsRule j, JCloudsCloud c, int retentionTime) throws Exception {
        final JCloudsSlave agent = agent(j, c)
                .retentionTime(retentionTime)
                .launcher(new StubAgents.FailingLauncher())
                .retentionStrategy(strategy)
                .add();
        try {
            computer(agent).connect(false).get();
        } catch (ExecutionException expected) {
            // The launch fails.
        }
        awaitCondition(() -> computer(agent).getOfflineCause() instanceof OfflineCause.LaunchFailed, "failed launch");
        return agent;
    }
}
