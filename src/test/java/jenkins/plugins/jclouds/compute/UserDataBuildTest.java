/*
 * Copyright 2016 Fritz Elfert
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package jenkins.plugins.jclouds.compute;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import jenkins.plugins.jclouds.config.ConfigHelper;
import jenkins.plugins.jclouds.config.UserDataBoothook;
import jenkins.plugins.jclouds.config.UserDataInclude;
import jenkins.plugins.jclouds.config.UserDataIncludeOnce;
import jenkins.plugins.jclouds.config.UserDataScript;
import jenkins.plugins.jclouds.config.UserDataUpstart;
import jenkins.plugins.jclouds.config.UserDataYaml;
import org.jenkinsci.lib.configprovider.model.Config;
import org.jenkinsci.plugins.configfiles.GlobalConfigFiles;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Building the user data of an instance from several config files.
 */
@WithJenkins
class UserDataBuildTest {

    @Test
    void testBuildStrip(JenkinsRule j) throws Exception {
        final List<String> idlist = new ArrayList<>();
        idlist.add(save(new UserDataBoothook(id(), "test1.cfg", "", "#cloud-boothook\nfoo 1\n")));
        idlist.add(save(new UserDataInclude(id(), "test2.cfg", "", "#include\nfoo 2\n")));
        idlist.add(save(new UserDataIncludeOnce(id(), "test3.cfg", "", "#include-once\nfoo 3\n")));
        idlist.add(save(new UserDataScript(id(), "test4.cfg", "", "#!/bin/sh\nfoo 4\n")));
        idlist.add(save(new UserDataUpstart(id(), "test5.cfg", "", "#upstart-job\nfoo 5\n")));
        idlist.add(save(new UserDataYaml(id(), "test6.cfg", "", "#cloud-config\nfoo 6\n")));
        byte[] udata = ConfigHelper.buildUserData(idlist, null, false);
        String sudata = new String(udata, StandardCharsets.UTF_8);

        assertFalse(sudata.contains("#cloud-boothook\n"), "Result contains boothook signature");
        assertFalse(sudata.contains("#include\n"), "Result contains include signature");
        assertFalse(sudata.contains("#include-once\n"), "Result contains include-once signature");
        assertTrue(sudata.contains("#!/bin/sh\n"), "Result contains shellscript signature");
        assertFalse(sudata.contains("#upstart-job\n"), "Result contains upstart-job signature");
        assertFalse(sudata.contains("#cloud-config\n"), "Result contains cloud-config signature");

        assertTrue(sudata.contains("foo 1\n"), "Result contains boothook content");
        assertTrue(sudata.contains("foo 2\n"), "Result contains include content");
        assertTrue(sudata.contains("foo 3\n"), "Result contains include-once content");
        assertTrue(sudata.contains("#!/bin/sh\nfoo 4\n"), "Result contains shellscript content");
        assertTrue(sudata.contains("foo 5\n"), "Result contains upstart-job content");
        assertTrue(sudata.contains("foo 6\n"), "Result contains cloud-config content");
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }

    private static String save(Config c) {
        GlobalConfigFiles.get().save(c);
        return c.id;
    }
}
