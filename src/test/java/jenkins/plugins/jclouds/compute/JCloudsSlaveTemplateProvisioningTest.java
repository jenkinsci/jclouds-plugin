package jenkins.plugins.jclouds.compute;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.model.TaskListener;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jenkins.plugins.jclouds.compute.internal.JCloudsNodeMetadata;
import jenkins.plugins.jclouds.config.UserDataScript;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.jclouds.compute.ComputeService;
import org.jclouds.compute.RunNodesException;
import org.jclouds.compute.domain.NodeMetadata;
import org.jclouds.compute.domain.OsFamily;
import org.jclouds.compute.domain.Template;
import org.jclouds.compute.domain.TemplateBuilder;
import org.jclouds.compute.domain.internal.TemplateImpl;
import org.jclouds.compute.options.TemplateOptions;
import org.jclouds.scriptbuilder.domain.Statement;
import org.jclouds.scriptbuilder.domain.StatementList;
import org.jclouds.scriptbuilder.statements.login.AdminAccess;
import org.jenkinsci.plugins.configfiles.GlobalConfigFiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Provisioning of new instances by {@link JCloudsSlaveTemplate#get()}, using jclouds' "stub" provider.
 * <p>The compute service of the cloud records what the template sends, can inject failures,
 * and never runs init scripts, which jclouds would do via ssh.
 */
@WithJenkins
class JCloudsSlaveTemplateProvisioningTest {

    private JenkinsRule j;
    private TestCloud cloud;
    private String jenkinsKey;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        cloud = new TestCloud();
        jenkinsKey = TestHelper.createRsaCredential("builder");
    }

    @Test
    void testImageHardwareAndLocationAreSelectedById() throws Exception {
        final Spec s = new Spec();
        s.imageId = "26";
        s.hardwareId = "medium";
        s.locationId = "stub";

        final JCloudsNodeMetadata nmd = s.template().get();

        final Template t = cloud.lastSent();
        assertThat(t.getImage().getId(), equalTo("26"));
        assertThat(t.getHardware().getId(), equalTo("medium"));
        assertThat(t.getLocation().getId(), equalTo("stub"));
        assertThat(nmd.getImageId(), equalTo("26"));
        assertThat(nmd.getGroup(), equalTo("pfx-tpl"));
        assertThat(nmd.getUserMetadata(), equalTo(Map.of("Name", "tpl")));
        assertThat(nmd.getStatus(), equalTo(NodeMetadata.Status.RUNNING));
    }

    @Test
    void testImageIsSelectedByOsFamilyAndVersion() throws Exception {
        final Spec s = new Spec();
        s.osFamily = "centos";
        s.osVersion = "7.3";

        s.template().get();

        final Template t = cloud.lastSent();
        assertThat(t.getImage().getOperatingSystem().getFamily(), equalTo(OsFamily.CENTOS));
        assertThat(t.getImage().getOperatingSystem().getVersion(), equalTo("7.3"));
    }

    @Test
    void testImageIsSelectedByNameRegex() throws Exception {
        final Spec s = new Spec();
        s.imageNameRegex = "WINDOWS";

        s.template().get();

        assertThat(cloud.lastSent().getImage().getName(), equalTo("WINDOWS"));
        assertThat(cloud.cacheReloads, equalTo(0));
    }

    @Test
    void testHardwareIsSelectedByCoresAndRam() throws Exception {
        final Spec s = new Spec();
        s.cores = 4;
        s.ram = 4000;

        s.template().get();

        assertThat(cloud.lastSent().getHardware().getId(), equalTo("medium"));
    }

    @Test
    void testNetworksSecurityGroupsAndPortsAreSet() throws Exception {
        final Spec s = new Spec();
        s.networks = "net1,net2";
        s.securityGroups = "sg1,sg2";

        s.template().get();

        final TemplateOptions o = cloud.lastSent().getOptions();
        assertThat(o.getNetworks(), containsInAnyOrder("net1", "net2"));
        assertThat(o.getGroups(), containsInAnyOrder("sg1", "sg2"));
        assertThat(o.getInboundPorts()[0], equalTo(22));
        assertThat(o.getUserMetadata(), equalTo(Map.of("Name", "tpl")));
    }

    @Test
    void testReplacedImageIsResolvedAgainBeforeCreating() throws Exception {
        final Spec s = new Spec();
        s.imageNameRegex = "UBUNTU";
        // The provider no longer knows the cached image.
        cloud.missingImages = 1;

        final JCloudsNodeMetadata nmd = s.template().get();

        assertThat(cloud.cacheReloads, equalTo(1));
        assertThat(cloud.sent.size(), equalTo(1));
        assertThat(nmd, notNullValue());
    }

    @Test
    void testImageErrorIsRetriedWithAReloadedImageCache() throws Exception {
        final Spec s = new Spec();
        s.imageNameRegex = "UBUNTU";
        cloud.failures.add("Can not find requested image");

        final JCloudsNodeMetadata nmd = s.template().get();

        assertThat(cloud.sent.size(), equalTo(2));
        assertThat(cloud.cacheReloads, equalTo(1));
        assertThat(cloud.destroyed.size(), equalTo(1));
        assertThat(nmd.getId(), not(equalTo(cloud.destroyed.get(0))));
    }

    @Test
    void testImageErrorIsRetriedOnlyOnce() throws Exception {
        final Spec s = new Spec();
        s.imageNameRegex = "UBUNTU";
        cloud.failures.add("Can not find requested image");
        cloud.failures.add("Can not find requested image");

        final RuntimeException x =
                assertThrows(RuntimeException.class, () -> s.template().get());

        assertThat(x.getCause(), instanceOf(RunNodesException.class));
        assertThat(cloud.sent.size(), equalTo(2));
        assertThat(cloud.destroyed.size(), equalTo(2));
    }

    @Test
    void testOtherErrorsAreNotRetried() throws Exception {
        final Spec s = new Spec();
        s.imageNameRegex = "UBUNTU";
        cloud.failures.add("Quota exceeded");

        final RuntimeException x =
                assertThrows(RuntimeException.class, () -> s.template().get());

        assertThat(x.getCause(), instanceOf(RunNodesException.class));
        assertThat(cloud.sent.size(), equalTo(1));
        assertThat(cloud.cacheReloads, equalTo(0));
        assertThat(cloud.destroyed.size(), equalTo(1));
    }

    @Test
    void testImageErrorWithAFixedImageIdIsNotRetried() throws Exception {
        final Spec s = new Spec();
        s.imageId = "57";
        cloud.failures.add("Can not find requested image");

        assertThrows(RuntimeException.class, () -> s.template().get());

        assertThat(cloud.sent.size(), equalTo(1));
        assertThat(cloud.destroyed.size(), equalTo(1));
    }

    @Test
    void testPreExistingUserWithoutInitScriptRunsNothing() throws Exception {
        final Spec s = new Spec();

        s.template().get();

        final TemplateOptions o = cloud.lastSent().getOptions();
        assertThat(o.getRunScript(), nullValue());
        assertThat(o.getLoginUser(), nullValue());
    }

    @Test
    void testPreExistingUserRunsTheInitScriptAsJenkinsUser() throws Exception {
        final Spec s = new Spec();
        s.initScriptId = config("#!/bin/sh\necho hello\n");

        s.template().get();

        final TemplateOptions o = cloud.lastSent().getOptions();
        assertThat(
                o.getRunScript().render(org.jclouds.scriptbuilder.domain.OsFamily.UNIX), containsString("echo hello"));
        assertThat(o.getLoginUser(), equalTo("builder"));
        assertThat(o.getLoginPrivateKey(), equalTo(TestHelper.rsaPrivateKey()));
    }

    @Test
    void testJenkinsUserIsCreatedByTheInitScript() throws Exception {
        final Spec s = new Spec();
        s.preExistingJenkinsUser = false;
        s.fsRoot = "/var/builder";
        s.initScriptId = config("#!/bin/sh\necho hello\n");

        s.template().get();

        final Statement script = cloud.lastSent().getOptions().getRunScript();
        assertThat(script, instanceOf(StatementList.class));
        final List<Statement> parts = new ArrayList<>(((StatementList) script).delegate());
        assertThat(parts.size(), equalTo(3));
        assertThat(parts.get(0), instanceOf(AdminAccess.class));
        final String rest = parts.get(1).render(org.jclouds.scriptbuilder.domain.OsFamily.UNIX)
                + parts.get(2).render(org.jclouds.scriptbuilder.domain.OsFamily.UNIX);
        assertThat(rest, containsString("mkdir -p /var/builder"));
        assertThat(rest, containsString("chown builder /var/builder"));
        assertThat(rest, containsString("echo hello"));
    }

    @Test
    void testAdminPasswordIsUsedWithoutInitScript() throws Exception {
        final Spec s = new Spec();
        s.adminCredentialsId = CredentialsHelper.storeCredentials(
                new UsernamePasswordCredentialsImpl(CredentialsScope.SYSTEM, null, "admin", "root2", "adminpw"));

        s.template().get();

        final TemplateOptions o = cloud.lastSent().getOptions();
        assertThat(o.getLoginUser(), equalTo("root2"));
        assertThat(o.getLoginPassword(), equalTo("adminpw"));
    }

    @Test
    void testInitScriptRunsAsJenkinsUserIfTheAdminCredentialsHaveNoKey() throws Exception {
        final Spec s = new Spec();
        s.preExistingJenkinsUser = false;
        s.adminCredentialsId = CredentialsHelper.storeCredentials(
                new UsernamePasswordCredentialsImpl(CredentialsScope.SYSTEM, null, "admin", "root2", "adminpw"));

        s.template().get();

        // Intentional: the init script needs a key, so the jenkins user's key is used instead.
        final TemplateOptions o = cloud.lastSent().getOptions();
        assertThat(o.getLoginUser(), equalTo("builder"));
        assertThat(o.getLoginPrivateKey(), equalTo(TestHelper.rsaPrivateKey()));
        assertThat(o.getRunScript(), notNullValue());
    }

    @Test
    void testAdminKeyIsUsedForTheInitScript() throws Exception {
        final Spec s = new Spec();
        s.preExistingJenkinsUser = false;
        s.adminCredentialsId = TestHelper.createRsaCredential("ubuntu");

        s.template().get();

        final TemplateOptions o = cloud.lastSent().getOptions();
        assertThat(o.getLoginUser(), equalTo("ubuntu"));
        assertThat(o.getLoginPrivateKey(), equalTo(TestHelper.rsaPrivateKey()));
        assertThat(o.getRunScript(), notNullValue());
    }

    @Test
    void testUserDataIsPassed() throws Exception {
        final Spec s = new Spec();
        s.userData = List.of(new UserData(config("#!/bin/sh\necho userdata\n")));

        s.template().get();

        final RecordingOptions o = (RecordingOptions) cloud.lastSent().getOptions();
        assertThat(new String(o.userData, StandardCharsets.UTF_8), equalTo("#!/bin/sh\necho userdata\n"));
    }

    @Test
    void testUserDataIsSkippedIfTheProviderDoesNotSupportIt() throws Exception {
        final Spec s = new Spec();
        s.userData = List.of(new UserData(config("#!/bin/sh\necho userdata\n")));
        cloud.plainOptions = true;

        final JCloudsNodeMetadata nmd = s.template().get();

        assertThat(nmd, notNullValue());
    }

    @Test
    void testProvisionedAgentUsesTheNewNode() throws Exception {
        final Spec s = new Spec();
        s.labels = "a b";
        j.jenkins.clouds.add(cloud);

        final JCloudsSlave agent = s.template().provisionSlave(TaskListener.NULL, null);

        final NodeMetadata created = cloud.created.get(0);
        assertThat(agent.getNodeName(), equalTo(created.getName()));
        assertThat(agent.getNodeMetaData().getId(), equalTo(created.getId()));
        assertThat(agent.getLabelString(), equalTo("a b"));
        assertThat(agent.getCloudName(), equalTo(cloud.name));
    }

    private static String config(String content) {
        final String id = UUID.randomUUID().toString();
        GlobalConfigFiles.get().save(new UserDataScript(id, "script", "", content));
        return id;
    }

    /** The settings of a template, with defaults that need neither an init script nor a key pair. */
    private final class Spec {
        String imageId;
        String imageNameRegex;
        String hardwareId;
        double cores = 1;
        int ram = 512;
        String osFamily;
        String osVersion;
        String locationId;
        String labels = "";
        String initScriptId;
        boolean preExistingJenkinsUser = true;
        String fsRoot;
        String networks;
        String securityGroups;
        String adminCredentialsId;
        List<UserData> userData;

        JCloudsSlaveTemplate template() {
            final JCloudsSlaveTemplate t = new JCloudsSlaveTemplate(
                    "tpl",
                    imageId,
                    imageNameRegex,
                    hardwareId,
                    cores,
                    ram,
                    osFamily,
                    osVersion,
                    locationId,
                    labels,
                    "Description",
                    initScriptId,
                    1 /* numExecutors */,
                    false /* stopOnTerminate */,
                    null /* jvmOptions */,
                    preExistingJenkinsUser,
                    fsRoot,
                    false /* allowSudo */,
                    false /* installPrivateKey */,
                    null /* overrideRetentionTime */,
                    false /* hasOverrideRetentionTime */,
                    0 /* spoolDelayMs */,
                    false /* assignFloatingIp */,
                    false /* waitPhoneHome */,
                    0 /* waitPhoneHomeTimeout */,
                    null /* keyPairName */,
                    false /* assignPublicIp */,
                    networks,
                    securityGroups,
                    jenkinsKey,
                    adminCredentialsId,
                    "NORMAL",
                    false /* useConfigDrive */,
                    false /* isPreemptible */,
                    userData,
                    null /* preferredAddress */,
                    false /* useJnlp */,
                    false /* jnlpProvision */);
            cloud.addTemplate(t);
            return t;
        }
    }

    /** Options of a provider that supports user data. */
    public static final class RecordingOptions extends TemplateOptions {
        byte[] userData;

        public RecordingOptions userData(byte[] data) {
            userData = data;
            return this;
        }
    }

    /** A stub cloud whose compute service records and manipulates the requests of the template. */
    private final class TestCloud extends JCloudsCloud {
        final List<Template> sent = new ArrayList<>();
        final List<NodeMetadata> created = new ArrayList<>();
        final List<String> destroyed = new ArrayList<>();
        /** Messages of creation failures to inject, one per attempt. */
        final Deque<String> failures = new ArrayDeque<>();
        /** How often the provider claims not to know an image. */
        int missingImages;

        int cacheReloads;
        boolean plainOptions;
        private transient ComputeService proxy;

        TestCloud() throws Exception {
            super(
                    "stub-" + UUID.randomUUID(),
                    "stub",
                    stubCredentials(),
                    null,
                    null,
                    10,
                    30,
                    0,
                    600 * 1000,
                    600 * 1000,
                    null,
                    "pfx",
                    true,
                    new ArrayList<>());
        }

        Template lastSent() {
            return sent.get(sent.size() - 1);
        }

        @Override
        public synchronized ComputeService getCompute() {
            if (null == proxy) {
                final ComputeService real = super.getCompute();
                proxy = (ComputeService) Proxy.newProxyInstance(
                        getClass().getClassLoader(), new Class<?>[] {ComputeService.class}, (p, m, args) -> {
                            switch (m.getName()) {
                                case "templateBuilder":
                                    return builder(real.templateBuilder());
                                case "getImage":
                                    if (missingImages > 0) {
                                        missingImages--;
                                        return null;
                                    }
                                    return invoke(real, m, args);
                                case "createNodesInGroup":
                                    if (3 == args.length && args[2] instanceof Template) {
                                        return create(real, (String) args[0], (Template) args[2]);
                                    }
                                    return invoke(real, m, args);
                                case "destroyNode":
                                    destroyed.add((String) args[0]);
                                    return invoke(real, m, args);
                                default:
                                    return invoke(real, m, args);
                            }
                        });
            }
            return proxy;
        }

        private Object create(ComputeService real, String group, Template t) throws RunNodesException {
            sent.add(t);
            // Create the node without the init script, which jclouds would run via ssh.
            final Template clean = real.templateBuilder()
                    .imageId(t.getImage().getId())
                    .hardwareId(t.getHardware().getId())
                    .locationId(t.getLocation().getId())
                    .build();
            clean.getOptions().userMetadata(t.getOptions().getUserMetadata());
            final NodeMetadata node =
                    real.createNodesInGroup(group, 1, clean).iterator().next();
            final String failure = failures.poll();
            if (null != failure) {
                final Exception x = new IllegalStateException(failure);
                throw new RunNodesException(
                        group, 1, t, Collections.emptySet(), Map.of(node.getId(), x), Map.of(node, x));
            }
            created.add(node);
            return Collections.singleton(node);
        }

        /** Counts reloads of the image cache, and lets built templates use {@link RecordingOptions}. */
        private TemplateBuilder builder(TemplateBuilder real) {
            return (TemplateBuilder) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {TemplateBuilder.class}, (p, m, args) -> {
                        if ("forceCacheReload".equals(m.getName())) {
                            cacheReloads++;
                        }
                        final Object ret = invoke(real, m, args);
                        if ("build".equals(m.getName())) {
                            final Template t = (Template) ret;
                            return new TemplateImpl(
                                    t.getImage(),
                                    t.getHardware(),
                                    t.getLocation(),
                                    plainOptions ? new TemplateOptions() : new RecordingOptions());
                        }
                        return ret == real ? p : ret;
                    });
        }
    }

    private static String stubCredentials() throws Exception {
        // The stub provider keeps its nodes per identity for the whole JVM, so use a fresh one.
        final StandardUsernameCredentials suc = new UsernamePasswordCredentialsImpl(
                CredentialsScope.SYSTEM, null, "stub", "identity-" + UUID.randomUUID(), "credential");
        return CredentialsHelper.storeCredentials(suc);
    }

    private static Object invoke(Object target, Method m, Object[] args) throws Throwable {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException x) {
            throw x.getCause();
        }
    }
}
