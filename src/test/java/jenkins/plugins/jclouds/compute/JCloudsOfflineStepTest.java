package jenkins.plugins.jclouds.compute;

import static jenkins.plugins.jclouds.compute.StubAgents.agent;
import static jenkins.plugins.jclouds.compute.StubAgents.computer;
import static jenkins.plugins.jclouds.compute.StubAgents.createCloud;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import hudson.slaves.DumbSlave;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import hudson.util.OneShotEvent;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.FailureBuilder;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.UnstableBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The post-build step, which takes a jclouds agent offline, depending on the build result.
 */
@WithJenkins
class JCloudsOfflineStepTest {

    @Test
    void testFailedBuildTakesTheAgentOffline(JenkinsRule j) throws Exception {
        final JCloudsSlave agent = agent(j, createCloud(j, 30, 0)).online();
        final FreeStyleProject p = project(j, agent, "Broken by build ${BUILD_NUMBER}", "FAILURE");
        p.getBuildersList().add(new FailureBuilder());

        final FreeStyleBuild b = j.buildAndAssertStatus(Result.FAILURE, p);

        j.assertLogContains("NOTICE: Setting node", b);
        assertThat(computer(agent).getNode().getTemporaryOfflineCause(), notNullValue());
        // The message is expanded, and names the build.
        assertThat(
                computer(agent).getOfflineCauseReason(),
                equalTo("In build " + b.getExternalizableId() + ": Broken by build " + b.getNumber()));
    }

    @Test
    void testBetterResultThanTheConditionKeepsTheAgentOnline(JenkinsRule j) throws Exception {
        final JCloudsSlave agent = agent(j, createCloud(j, 30, 0)).online();
        final FreeStyleProject p = project(j, agent, "Broken", "FAILURE");
        p.getBuildersList().add(new UnstableBuilder());

        final FreeStyleBuild b = j.buildAndAssertStatus(Result.UNSTABLE, p);

        j.assertLogContains("Skipping action, build result is UNSTABLE", b);
        assertThat(computer(agent).getNode().getTemporaryOfflineCause(), nullValue());
    }

    @Test
    void testResultEqualToTheConditionTakesTheAgentOffline(JenkinsRule j) throws Exception {
        final JCloudsSlave agent = agent(j, createCloud(j, 30, 0)).online();
        final FreeStyleProject p = project(j, agent, "Unstable", "UNSTABLE");
        p.getBuildersList().add(new UnstableBuilder());

        j.buildAndAssertStatus(Result.UNSTABLE, p);

        assertThat(computer(agent).getNode().getTemporaryOfflineCause(), notNullValue());
    }

    @Test
    void testOtherAgentsAreNotTakenOffline(JenkinsRule j) throws Exception {
        final DumbSlave other = j.createOnlineSlave();
        final FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedNode(other);
        p.getBuildersList().add(new FailureBuilder());
        p.getPublishersList().add(new JCloudsOfflineStep("Broken", "FAILURE"));

        final FreeStyleBuild b = j.buildAndAssertStatus(Result.FAILURE, p);

        j.assertLogContains("Not a jclouds instance", b);
        assertThat(other.toComputer().getNode().getTemporaryOfflineCause(), nullValue());
    }

    @Test
    void testMessageAndConditionAreRequired() {
        assertThrows(IllegalArgumentException.class, () -> new JCloudsOfflineStep(" ", "FAILURE"));
        assertThrows(IllegalArgumentException.class, () -> new JCloudsOfflineStep(null, "FAILURE"));
        assertThrows(IllegalArgumentException.class, () -> new JCloudsOfflineStep("Broken", " "));
        assertThrows(IllegalArgumentException.class, () -> new JCloudsOfflineStep("Broken", null));
        final JCloudsOfflineStep s = new JCloudsOfflineStep(" Broken ", " FAILURE ");
        assertThat(s.getMessage(), equalTo("Broken"));
        assertThat(s.getCondition(), equalTo("FAILURE"));
    }

    @Test
    void testIsOnlyOfferedWithACloudWithTemplates(JenkinsRule j) throws Exception {
        final JCloudsOfflineStep.DescriptorImpl d = descriptor(j);
        assertFalse(d.isApplicable(FreeStyleProject.class));
        final JCloudsCloud c = createCloud(j, 30, 0);
        assertFalse(d.isApplicable(FreeStyleProject.class));
        c.addTemplate(new BlockingTemplate("tpl", "label", new OneShotEvent()));
        assertTrue(d.isApplicable(FreeStyleProject.class));
    }

    @Test
    void testFormValidation(JenkinsRule j) {
        final JCloudsOfflineStep.DescriptorImpl d = descriptor(j);
        assertThat(d.doCheckMessage(null, "Broken").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckMessage(null, " ").kind, equalTo(FormValidation.Kind.ERROR));
        final ListBoxModel conditions = d.doFillConditionItems(null);
        assertThat(
                conditions.stream().map(o -> o.value).collect(Collectors.toList()),
                contains("UNSTABLE", "FAILURE", "ABORTED"));
        assertThat(d.getDisplayName(), containsString("offline"));
    }

    private static JCloudsOfflineStep.DescriptorImpl descriptor(JenkinsRule j) {
        return j.jenkins.getDescriptorByType(JCloudsOfflineStep.DescriptorImpl.class);
    }

    private static FreeStyleProject project(JenkinsRule j, JCloudsSlave agent, String message, String condition)
            throws Exception {
        final FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedNode(agent);
        p.getPublishersList().add(new JCloudsOfflineStep(message, condition));
        return p;
    }
}
