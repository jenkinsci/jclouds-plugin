package jenkins.plugins.jclouds.config;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import hudson.util.ListBoxModel;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import org.jenkinsci.lib.configprovider.model.Config;
import org.jenkinsci.plugins.configfiles.GlobalConfigFiles;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * {@link ConfigHelper} builds the user data of instances from config files, lists them in forms and
 * hashes them for the CLI.
 */
@WithJenkins
class ConfigHelperTest {

    @Test
    void testUserDataCanBeGzipped(JenkinsRule j) throws Exception {
        final String id = save(new UserDataScript(id(), "script", "comment", "#!/bin/sh\necho hello\n"));

        final byte[] gzipped = ConfigHelper.buildUserData(List.of(id), null, true);

        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gzipped))) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8), equalTo("#!/bin/sh\necho hello\n"));
        }
    }

    @Test
    void testMultipartUserDataHasAMimeVersion(JenkinsRule j) throws Exception {
        // cloudbase-init needs the MIME-Version header.
        final String script = save(new UserDataScript(id(), "script", "comment", "#!/bin/sh\necho hello\n"));
        final String yaml = save(new UserDataYaml(id(), "yaml", "comment", "#cloud-config\n"));

        final String udata =
                new String(ConfigHelper.buildUserData(List.of(script, yaml), null, false), StandardCharsets.UTF_8);

        final List<String> lines = List.of(udata.split("\n"));
        assertThat(lines.get(0), containsString("multipart/mixed"));
        assertThat(lines.get(2), equalTo("MIME-Version: 1.0"));
        assertThat(udata, containsString("echo hello"));
    }

    @Test
    void testNoUserData(JenkinsRule j) throws Exception {
        final String empty = save(new UserDataScript(id(), "empty", "comment", ""));

        assertThat(ConfigHelper.buildUserData(List.of(), null, false), nullValue());
        assertThat(ConfigHelper.buildUserData(List.of("nosuchid"), null, true), nullValue());
        assertThat(ConfigHelper.buildUserData(List.of(empty), null, false), nullValue());
        assertThat(ConfigHelper.getConfig(null), emptyString());
        assertThat(ConfigHelper.getConfig("nosuchid"), emptyString());
    }

    @Test
    void testFormListsUserDataAndInitScripts(JenkinsRule j) throws Exception {
        final String script = save(new UserDataScript(id(), "script", "my comment", "#!/bin/sh\n"));
        final String yaml = save(new UserDataYaml(id(), "yaml", null, "#cloud-config\n"));

        final ListBoxModel files = ConfigHelper.doFillFileItems(yaml);
        assertThat(values(files), equalTo(List.of("", script, yaml)));
        assertThat(names(files), hasItem(containsString("script [my comment]")));
        assertThat(selected(files), equalTo(List.of(yaml)));

        final ListBoxModel scripts = ConfigHelper.doFillInitScriptItems(script);
        assertThat(values(scripts), equalTo(List.of("", script)));
        assertThat(selected(scripts), equalTo(List.of(script)));
    }

    @Test
    void testConfigsWithoutNameOrCommentCanBeHashed(JenkinsRule j) throws Exception {
        // Name and comment are optional, e.g. when the config files are defined by configuration as code.
        final Config cfg = new UserDataScript(id(), null, null, "#!/bin/sh\n");
        final Config other = new UserDataScript(id(), null, null, "#!/bin/sh\necho\n");

        final Map<String, String> hashes = ConfigHelper.getUserDataHashesFromConfigs(List.of(cfg, other));

        assertThat(hashes.keySet(), hasSize(2));
        assertThat(hashes.get(cfg.id), not(equalTo(hashes.get(other.id))));
        assertThat(
                ConfigHelper.getUserDataHashesFromConfigs(List.of(new UserDataScript(id(), "", "", "#!/bin/sh\n")))
                        .values()
                        .iterator()
                        .next(),
                equalTo(hashes.get(cfg.id)));
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }

    private static String save(Config cfg) {
        cfg.setProviderId(cfg.getClass().getName());
        GlobalConfigFiles.get().save(cfg);
        return cfg.id;
    }

    private static List<String> values(ListBoxModel m) {
        return m.stream().map(o -> o.value).collect(Collectors.toList());
    }

    private static List<String> names(ListBoxModel m) {
        return m.stream().map(o -> o.name).collect(Collectors.toList());
    }

    private static List<String> selected(ListBoxModel m) {
        return m.stream().filter(o -> o.selected).map(o -> o.value).collect(Collectors.toList());
    }
}
