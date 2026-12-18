package jenkins.plugins.jclouds.compute;

import static jenkins.plugins.jclouds.compute.StubAgents.createCloud;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The checks and lists in the forms of clouds and templates, using jclouds' "stub" provider.
 * Its images have IDs like "1", "14" and "57", its hardware "small", "medium" and "large"
 * and its only location is "stub".
 */
@WithJenkins
class JCloudsCloudFormTest {

    private JenkinsRule j;
    private JCloudsCloud cloud;
    private JCloudsSlaveTemplate.DescriptorImpl templates;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        cloud = createCloud(j, 30, 0);
        templates = j.jenkins.getDescriptorByType(JCloudsSlaveTemplate.DescriptorImpl.class);
    }

    @Test
    void testLocationId() {
        assertOk(cloud.validateLocationId("stub"), "Location Id is valid.");
        assertOk(cloud.validateLocationId(""), "No location configured. jclouds automatically will choose one.");
        assertWarning(cloud.validateLocationId("stu"), "Sorry cannot find the location id, Did you mean: stub?");
        assertError(cloud.validateLocationId("nowhere"), "Invalid Location Id, please check the value and try again.");
    }

    @Test
    void testImageId() {
        assertOk(cloud.validateImageId("57"), "Image Id is valid.");
        assertError(cloud.validateImageId(" "), "Image Id shouldn&#039;t be empty");
        assertError(cloud.validateImageId("nosuchimage"), "Invalid Image Id, please check the value and try again.");
    }

    @Test
    void testExactIdIsFoundAmongSimilarOnes() {
        // The IDs "14", "19", "104" etc. contain "1" as well.
        assertOk(cloud.validateImageId("1"), "Image Id is valid.");
    }

    @Test
    void testHardwareId() {
        assertOk(cloud.validateHardwareId("small"), "Hardware Id is valid.");
        assertWarning(cloud.validateHardwareId("med"), "Sorry cannot find the hardware id, Did you mean: medium?");
        assertError(cloud.validateHardwareId(""), "Hardware Id should not be empty");
        assertError(cloud.validateHardwareId("xl"), "Invalid Hardware Id, please check the value and try again.");
    }

    @Test
    void testImageNameRegex() {
        // All images of the stub provider are named after their OS family, so no name is unique.
        assertError(
                cloud.validateImageNameRegex("UBUNTU"),
                "Ambiguous image name regex matches multiple images, please check the value and try again.");
        assertError(
                cloud.validateImageNameRegex("FOO.*"),
                "Image name regex does not match any image, please check the value and try again.");
        assertError(cloud.validateImageNameRegex("["), "Invalid image name regex syntax.");
        assertError(cloud.validateImageNameRegex(" "), "Image Name Regex should not be empty.");
    }

    @Test
    void testChecksNeedCredentials() throws Exception {
        final JCloudsCloud noCredentials = new JCloudsCloud(
                "nocredentials", "stub", null, null, null, 1, 30, 0, 1000, 1000, null, "pfx", true, List.of());
        assertError(noCredentials.validateLocationId("stub"), "No cloud credentials provided.");
        assertError(noCredentials.validateImageId("57"), "No cloud credentials specified.");
        assertError(noCredentials.validateHardwareId("small"), "No cloud credentials provided.");
        assertError(noCredentials.validateImageNameRegex("UBUNTU"), "No cloud credentials specified.");
    }

    @Test
    void testHardwareAndLocationsAreListed() {
        final ListBoxModel hw = new ListBoxModel();
        cloud.fillHardwareIdItems(hw);
        assertThat(values(hw), equalTo(List.of("large", "medium", "small")));
        assertThat(hw.get(0).name, startsWith("large ("));

        final ListBoxModel loc = new ListBoxModel();
        cloud.fillLocationIdItems(loc);
        assertThat(values(loc), equalTo(List.of("stub")));
    }

    @Test
    void testTemplateFormDelegatesToItsCloud() {
        assertOk(templates.doValidateImageId(cloud.name, "57"), "Image Id is valid.");
        assertOk(templates.doValidateHardwareId(cloud.name, "small"), "Hardware Id is valid.");
        assertOk(templates.doValidateLocationId(cloud.name, "stub"), "Location Id is valid.");
        assertError(
                templates.doValidateImageNameRegex(cloud.name, "FOO.*"),
                "Image name regex does not match any image, please check the value and try again.");
        assertError(templates.doValidateImageId("nosuchcloud", "57"), "Unable to find parent cloud");
        assertError(templates.doValidateHardwareId("nosuchcloud", "small"), "Unable to find parent cloud");
        assertError(templates.doValidateLocationId("nosuchcloud", "stub"), "Unable to find parent cloud");
        assertError(templates.doValidateImageNameRegex("nosuchcloud", "UBUNTU"), "Unable to find parent cloud");
    }

    @Test
    void testConnection() throws Exception {
        final JCloudsCloud.DescriptorImpl d = j.jenkins.getDescriptorByType(JCloudsCloud.DescriptorImpl.class);
        final String cred = cloud.getCloudCredentialsId();
        assertOk(d.doTestConnection("stub", cred, "key", "", "", false), "Connection succeeded!");
        assertError(d.doTestConnection("stub", " ", "key", "", "", false), "Cloud credentials not specified.");
        assertError(d.doTestConnection("stub", cred, "", "", "", false), "Cloud RSA key is not specified.");
        final FormValidation unknown = d.doTestConnection("stub", "nosuchcredentials", "key", "", "", false);
        assertThat(unknown.kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(unknown.getMessage(), startsWith("Cannot connect to specified cloud"));
    }

    private static void assertOk(FormValidation v, String message) {
        assertThat(v.getMessage(), v.kind, equalTo(FormValidation.Kind.OK));
        assertThat(v.getMessage(), equalTo(message));
    }

    private static void assertWarning(FormValidation v, String message) {
        assertThat(v.getMessage(), v.kind, equalTo(FormValidation.Kind.WARNING));
        assertThat(v.getMessage(), containsString(message));
    }

    private static void assertError(FormValidation v, String message) {
        assertThat(v.getMessage(), v.kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(v.getMessage(), startsWith(message));
    }

    private static List<String> values(ListBoxModel m) {
        return m.stream().map(o -> o.value).collect(Collectors.toList());
    }
}
