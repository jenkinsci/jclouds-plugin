package jenkins.plugins.jclouds.compute;

import static jenkins.plugins.jclouds.compute.StubAgents.createCloud;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;

import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import hudson.util.OneShotEvent;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The form of {@link InstancesToRun}, which selects the cloud and template of supplemental instances.
 */
@WithJenkins
class InstancesToRunDescriptorTest {

    @Test
    void testOnlyCloudsWithTemplatesAreOffered(JenkinsRule j) throws Exception {
        final InstancesToRun.DescriptorImpl d = descriptor(j);
        assertThat(d.defaultCloudName(), equalTo(""));
        assertThat(values(d.doFillCloudNameItems(null)), empty());

        final JCloudsCloud c = createCloud(j, 30, 0);
        assertThat(values(d.doFillCloudNameItems(null)), empty());

        c.addTemplate(new BlockingTemplate("tpl-a", "a", new OneShotEvent()));
        assertThat(d.defaultCloudName(), equalTo(c.name));
        assertThat(values(d.doFillCloudNameItems(null)), contains(c.name));
    }

    @Test
    void testTemplatesOfTheSelectedCloudAreOffered(JenkinsRule j) throws Exception {
        final InstancesToRun.DescriptorImpl d = descriptor(j);
        final JCloudsCloud c = createCloud(j, 30, 0);
        c.addTemplate(new BlockingTemplate("tpl-a", "a", new OneShotEvent()));
        c.addTemplate(new BlockingTemplate("tpl-b", "b", new OneShotEvent()));

        assertThat(values(d.doFillTemplateNameItems(null, c.name)), contains("tpl-a", "tpl-b"));
        assertThat(values(d.doFillTemplateNameItems(null, "nosuchcloud")), empty());
    }

    @Test
    void testCountMustBePositive(JenkinsRule j) {
        final InstancesToRun.DescriptorImpl d = descriptor(j);
        assertThat(d.doCheckCount("2").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckCount("0").kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(d.doCheckCount("x").kind, equalTo(FormValidation.Kind.ERROR));
    }

    private static InstancesToRun.DescriptorImpl descriptor(JenkinsRule j) {
        return j.jenkins.getDescriptorByType(InstancesToRun.DescriptorImpl.class);
    }

    private static List<String> values(ListBoxModel m) {
        return m.stream().map(o -> o.value).collect(Collectors.toList());
    }
}
