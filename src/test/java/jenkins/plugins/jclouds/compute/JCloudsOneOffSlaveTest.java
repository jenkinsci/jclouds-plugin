package jenkins.plugins.jclouds.compute;

import static jenkins.plugins.jclouds.compute.StubAgents.agent;
import static jenkins.plugins.jclouds.compute.StubAgents.computer;
import static jenkins.plugins.jclouds.compute.StubAgents.createCloud;
import static jenkins.plugins.jclouds.compute.StubAgents.registered;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * A single-use agent is taken offline after its build, and removed by its retention strategy.
 */
@WithJenkins
class JCloudsOneOffSlaveTest {

    @Test
    void testAgentIsTakenOfflineAndRemovedAfterItsBuild(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 30, 0);
        final JCloudsRetentionStrategy strategy = new JCloudsRetentionStrategy();
        final JCloudsSlave agent =
                agent(j, c).retentionTime(60).retentionStrategy(strategy).online();
        final FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedNode(agent);
        p.getBuildWrappersList().add(new JCloudsOneOffSlave());

        final FreeStyleBuild b = j.buildAndAssertSuccess(p);

        j.assertLogContains("Taking single-use agent " + agent.getNodeName() + " offline.", b);
        assertThat(computer(agent).getNode().getTemporaryOfflineCause(), notNullValue());
        assertThat(
                computer(agent).getOfflineCauseReason(),
                containsString(jenkins.plugins.jclouds.cli.Messages.ONE_OFF_CAUSE()));
        assertThat(computer(agent).getRetentionTime(), equalTo(0));

        Thread.sleep(10);
        strategy.check(computer(agent));
        assertThat(registered(j, agent), nullValue());
    }

    @Test
    void testOtherAgentsAreNotTouched(JenkinsRule j) throws Exception {
        final FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedNode(j.jenkins);
        p.getBuildWrappersList().add(new JCloudsOneOffSlave());

        final FreeStyleBuild b = j.buildAndAssertSuccess(p);

        j.assertLogContains("Not a single-use agent", b);
        assertThat(j.jenkins.toComputer(), notNullValue());
        assertTrue(j.jenkins.toComputer().isOnline());
    }
}
