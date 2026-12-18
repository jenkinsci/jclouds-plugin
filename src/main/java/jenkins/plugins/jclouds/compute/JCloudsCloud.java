/*
 * Copyright 2010-2016 Adrian Cole, Andrew Bayer, Fritz Elfert, Marat Mavlyutov, Monty Taylor, Vijay Kiran et. al.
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

import static org.jclouds.reflect.Reflection2.typeToken;

import com.cloudbees.jenkins.plugins.sshcredentials.SSHUserPrivateKey;
import com.cloudbees.jenkins.plugins.sshcredentials.impl.BasicSSHUserPrivateKey;
import com.cloudbees.plugins.credentials.CredentialsMatchers;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.common.StandardUsernameListBoxModel;
import com.google.common.base.Predicate;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSet.Builder;
import com.google.common.collect.ImmutableSortedSet;
import com.google.common.collect.Iterables;
import com.google.inject.Module;
import com.thoughtworks.xstream.converters.UnmarshallingContext;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.Functions;
import hudson.RelativePath;
import hudson.Util;
import hudson.init.InitMilestone;
import hudson.init.Initializer;
import hudson.model.Computer;
import hudson.model.Descriptor;
import hudson.model.Failure;
import hudson.model.ItemGroup;
import hudson.model.Label;
import hudson.model.Node;
import hudson.model.Queue;
import hudson.model.Result;
import hudson.model.Run;
import hudson.security.ACL;
import hudson.security.AccessControlled;
import hudson.slaves.Cloud;
import hudson.slaves.NodeProvisioner;
import hudson.slaves.NodeProvisioner.PlannedNode;
import hudson.slaves.OfflineCause;
import hudson.util.ComboBoxModel;
import hudson.util.FormApply;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import hudson.util.Secret;
import hudson.util.StreamTaskListener;
import hudson.util.XStream2;
import jakarta.servlet.ServletException;
import java.io.Closeable;
import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import jenkins.model.Jenkins;
import jenkins.plugins.jclouds.cli.CliMessages;
import jenkins.plugins.jclouds.cli.Messages;
import jenkins.plugins.jclouds.compute.internal.RunningNode;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import jenkins.plugins.jclouds.internal.LocationHelper;
import jenkins.plugins.jclouds.internal.SSHPublicKeyExtractor;
import jenkins.plugins.jclouds.modules.JenkinsConfigurationModule;
import net.sf.json.JSONObject;
import org.jclouds.Constants;
import org.jclouds.ContextBuilder;
import org.jclouds.apis.Apis;
import org.jclouds.compute.ComputeService;
import org.jclouds.compute.ComputeServiceContext;
import org.jclouds.compute.config.ComputeServiceProperties;
import org.jclouds.compute.domain.ComputeMetadata;
import org.jclouds.compute.domain.Hardware;
import org.jclouds.compute.domain.Image;
import org.jclouds.compute.domain.NodeMetadata;
import org.jclouds.compute.options.TemplateOptions;
import org.jclouds.domain.Location;
import org.jclouds.location.reference.LocationConstants;
import org.jclouds.logging.jdk.config.JDKLoggingModule;
import org.jclouds.providers.Providers;
import org.jclouds.sshj.config.SshjSshClientModule;
import org.jenkinsci.plugins.cloudstats.CloudStatistics;
import org.jenkinsci.plugins.cloudstats.ProvisioningActivity;
import org.jenkinsci.plugins.cloudstats.TrackedPlannedNode;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.DoNotUse;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.AncestorInPath;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.verb.POST;

/**
 * The JClouds version of the Jenkins Cloud.
 *
 * @author Vijay Kiran
 */
public class JCloudsCloud extends Cloud {

    static final Logger LOGGER = Logger.getLogger(JCloudsCloud.class.getName());

    /** @deprecated Not used anymore, but retained for backward compatibility during deserialization. */
    @Deprecated
    private final transient String identity;
    /** @deprecated Not used anymore, but retained for backward compatibility during deserialization. */
    @Deprecated
    private final transient Secret credential;

    public final String providerName;

    /** @deprecated Not used anymore, but retained for backward compatibility during deserialization. */
    @Deprecated
    private final transient String privateKey;
    /** @deprecated Not used anymore, but retained for backward compatibility during deserialization. */
    @Deprecated
    private final transient String publicKey; // NOPMD - unused private member

    /**
     * A provisioning, which has been planned, but whose agent has not been added to Jenkins yet.
     * Its instance may already exist at the provider: jclouds only returns it, after it is running
     * and its init script has finished. To count such an instance only once, every provisioning
     * remembers the instances, which already existed in its template's group when it was planned.
     * An instance, which is not among them and has no agent in Jenkins, may belong to the provisioning.
     */
    static final class InFlight {
        private static final AtomicLong SEQUENCE = new AtomicLong();

        /** The name of the template. */
        final String template;
        /**
         * IDs of the instances in the template's group, when the provisioning was planned,
         * or {@code null}, if they could not be determined. Then no instance is assigned to it.
         */
        final Set<String> knownIds;
        /** Orders provisionings by the time they were planned. */
        final long sequence = SEQUENCE.incrementAndGet();
        /** {@code true} for a supplemental node, which does not count against the template's instance cap. */
        final boolean supplemental;

        InFlight(final String template, @CheckForNull final Set<String> knownIds, final boolean supplemental) {
            this.template = template;
            this.knownIds = knownIds;
            this.supplemental = supplemental;
        }
    }

    /** Provisionings in flight. */
    private transient Set<InFlight> inFlight;

    public final String endPointUrl;
    public final String profile;
    private final int retentionTime;
    private final int errorRetentionTime;
    public int instanceCap;
    private CopyOnWriteArrayList<JCloudsSlaveTemplate> templates;
    public final int scriptTimeout;
    public final int startTimeout;
    private transient ComputeService compute;
    public final String zones;

    private String cloudGlobalKeyId;
    private String cloudCredentialsId;
    private String groupPrefix;
    private final boolean trustAll;
    /** Terminate idle agents of other templates, if the instance cap prevents provisioning. */
    private boolean reclaimIdleAgents;
    /** Provision agents as soon as builds wait for them, see {@link NoDelayProvisionerStrategy}. */
    private boolean noDelayProvisioning;

    /** How long capacity freed by terminating idle agents stays reserved for the label it was freed for. */
    static final long RESERVATION_TIMEOUT = TimeUnit.MINUTES.toMillis(15);

    /** Capacity freed by terminating idle agents, reserved for the label it was freed for. */
    private static final class Reservation {
        /** Names of the agents terminated for the label. */
        final Set<String> agents = new HashSet<>();
        /** When the reservation expires. */
        long expires;
    }

    /** Reservations per label. Guarded by {@code this}. */
    private transient Map<Label, Reservation> reservations;

    private transient List<PhoneHomeMonitor> phms;

    static List<String> getCloudNames() {
        List<String> cloudNames = new ArrayList<String>();
        for (Cloud c : Jenkins.get().clouds) {
            if (JCloudsCloud.class.isInstance(c)) {
                cloudNames.add(c.name);
            }
        }
        return cloudNames;
    }

    static JCloudsCloud getByName(String name) {
        return (JCloudsCloud) Jenkins.get().clouds.getByName(name);
    }

    public String getName() {
        return name;
    }

    public String getCloudCredentialsId() {
        return cloudCredentialsId;
    }

    /**
     * @return {@code true}, if idle agents of other templates are terminated when the instance cap
     * prevents provisioning an agent for a queued build.
     */
    public boolean isReclaimIdleAgents() {
        return reclaimIdleAgents;
    }

    @DataBoundSetter
    public void setReclaimIdleAgents(final boolean reclaimIdleAgents) {
        this.reclaimIdleAgents = reclaimIdleAgents;
    }

    /**
     * @return {@code true}, if agents are provisioned as soon as builds wait for them, instead of
     * Jenkins' gradual standard strategy.
     */
    public boolean isNoDelayProvisioning() {
        return noDelayProvisioning;
    }

    @DataBoundSetter
    public void setNoDelayProvisioning(final boolean noDelayProvisioning) {
        this.noDelayProvisioning = noDelayProvisioning;
    }

    public boolean getTrustAll() {
        return trustAll;
    }

    public void setCloudCredentialsId(final String value) {
        cloudCredentialsId = value;
    }

    public String getCloudGlobalKeyId() {
        return cloudGlobalKeyId;
    }

    public void setCloudGlobalKeyId(final String value) {
        cloudGlobalKeyId = value;
    }

    public String getGlobalPrivateKey() {
        return getPrivateKeyFromCredential(cloudGlobalKeyId);
    }

    public String getGlobalPublicKey() {
        return getPublicKeyFromCredential(cloudGlobalKeyId);
    }

    public String getGroupPrefix() {
        return groupPrefix;
    }

    String prependGroupPrefix(final String name) {
        if (null == name) {
            return null;
        }
        String tmp = Util.fixEmptyAndTrim(groupPrefix);
        return tmp == null ? name : tmp + "-" + name;
    }

    private String removeGroupPrefix(final String name) {
        if (null == name) {
            return null;
        }
        String tmp = Util.fixEmptyAndTrim(groupPrefix);
        if (null == tmp) {
            return name;
        }
        tmp = tmp.concat("-");
        return name.startsWith(tmp) ? name.substring(tmp.length()) : name;
    }

    private String getPrivateKeyFromCredential(final String id) {
        if (!isNullOrEmpty(id)) {
            SSHUserPrivateKey supk = CredentialsMatchers.firstOrNull(
                    CredentialsProvider.lookupCredentialsInItemGroup(SSHUserPrivateKey.class, null, null),
                    CredentialsMatchers.withId(id));
            if (null != supk) {
                return CredentialsHelper.getPrivateKey(supk);
            }
        }
        return "";
    }

    private String getPublicKeyFromCredential(final String id) {
        if (!isNullOrEmpty(id)) {
            try {
                return SSHPublicKeyExtractor.extract(getPrivateKeyFromCredential(id), null);
            } catch (IOException e) {
                LOGGER.warning(String.format("Error while extracting public key: %s", e));
            }
        }
        return "";
    }

    private FormValidation validateComputeContextParameters(final String provider, final String credId) {
        if (isNullOrEmpty(credId)) {
            return FormValidation.error("No cloud credentials specified.");
        }
        if (isNullOrEmpty(provider)) {
            return FormValidation.error("Provider Name shouldn't be empty");
        }
        return null;
    }

    boolean isUserDataSupported() {
        // GCE uses meta_data['user-data']
        if ("google-compute-engine".equals(providerName)) {
            return true;
        }
        // Temporary hack for digitalocean2
        if ("digitalocean2".equals(providerName)) {
            return true;
        }
        try (ComputeServiceContext ctx = ctx(providerName, cloudCredentialsId, endPointUrl, zones, trustAll)) {
            TemplateOptions o = ctx.getComputeService().templateOptions();
            o.getClass().getMethod("userData", new byte[0].getClass());
        } catch (ReflectiveOperationException x) {
            return false;
        }
        return true;
    }

    // Delegated here from JCloudsSlaveTemplate
    FormValidation validateLocationId(String locationId) {
        if (isNullOrEmpty(cloudCredentialsId)) {
            return FormValidation.error("No cloud credentials provided.");
        }
        if (isNullOrEmpty(providerName)) {
            return FormValidation.error("Provider Name shouldn't be empty");
        }
        if (isNullOrEmpty(locationId)) {
            return FormValidation.ok("No location configured. jclouds automatically will choose one.");
        }
        // Remove empty text/whitespace from the fields.
        locationId = Util.fixEmptyAndTrim(locationId);
        FormValidation result = FormValidation.error("Invalid Location Id, please check the value and try again.");
        try (ComputeServiceContext ctx = ctx(providerName, cloudCredentialsId, endPointUrl, zones, trustAll)) {
            Set<? extends Location> locations = ctx.getComputeService().listAssignableLocations();
            for (Location location : locations) {
                if (!location.getId().equals(locationId)) {
                    if (location.getId().contains(locationId)) {
                        return FormValidation.warning("Sorry cannot find the location id, " + "Did you mean: "
                                + location.getId() + "?\n" + location);
                    }
                } else {
                    return FormValidation.ok("Location Id is valid.");
                }
            }
        } catch (Exception ex) {
            result = FormValidation.error(
                    "Unable to check the location id, " + "please check if the credentials you provided are correct.",
                    ex);
        }
        return result;
    }

    // Delegated here from JCloudsSlaveTemplate
    FormValidation validateImageId(String imageId) {
        final FormValidation res = validateComputeContextParameters(providerName, cloudCredentialsId);
        if (null != res) {
            return res;
        }
        if (isNullOrEmpty(imageId)) {
            return FormValidation.error("Image Id shouldn't be empty");
        }
        // Remove empty text/whitespace from the fields.
        imageId = Util.fixEmptyAndTrim(imageId);
        try (ComputeServiceContext ctx = ctx(providerName, cloudCredentialsId, endPointUrl, zones, trustAll)) {
            final Set<? extends Image> images = ctx.getComputeService().listImages();
            if (images != null) {
                for (final Image image : images) {
                    if (!image.getId().equals(imageId)) {
                        if (image.getId().contains(imageId)) {
                            return FormValidation.warning("Sorry cannot find the image id, " + "Did you mean: "
                                    + image.getId() + "?\n" + image);
                        }
                    } else {
                        return FormValidation.ok("Image Id is valid.");
                    }
                }
            }
        } catch (Exception ex) {
            return FormValidation.error(
                    "Unable to check the image id, " + "please check if the clouds credentials.", ex);
        }
        return FormValidation.error("Invalid Image Id, please check the value and try again.");
    }

    // Delegated here from JCloudsSlaveTemplate
    FormValidation validateHardwareId(String hardwareId) {
        if (isNullOrEmpty(cloudCredentialsId)) {
            return FormValidation.error("No cloud credentials provided.");
        }
        if (isNullOrEmpty(providerName)) {
            return FormValidation.error("Provider Name should not be empty");
        }
        hardwareId = Util.fixEmptyAndTrim(hardwareId);
        if (null == hardwareId) {
            return FormValidation.error("Hardware Id should not be empty");
        }
        FormValidation result = FormValidation.error("Invalid Hardware Id, please check the value and try again.");
        try (ComputeServiceContext ctx = ctx(providerName, cloudCredentialsId, endPointUrl, zones, trustAll)) {
            Set<? extends Hardware> hardwareProfiles = ctx.getComputeService().listHardwareProfiles();
            for (Hardware hardware : hardwareProfiles) {
                if (!hardware.getId().equals(hardwareId)) {
                    if (hardware.getId().contains(hardwareId)) {
                        return FormValidation.warning("Sorry cannot find the hardware id, " + "Did you mean: "
                                + hardware.getId() + "?\n" + hardware);
                    }
                } else {
                    return FormValidation.ok("Hardware Id is valid.");
                }
            }
        } catch (Exception ex) {
            result = FormValidation.error(
                    "Unable to check the hardware id, " + "please check if the clouds credentials.", ex);
        }
        return result;
    }

    // Delegated here from JCloudsSlaveTemplate
    FormValidation validateImageNameRegex(String imageNameRegex) {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        final FormValidation res = validateComputeContextParameters(providerName, cloudCredentialsId);
        if (null != res) {
            return res;
        }
        // Remove empty text/whitespace from the fields.
        imageNameRegex = Util.fixEmptyAndTrim(imageNameRegex);
        if (isNullOrEmpty(imageNameRegex)) {
            return FormValidation.error("Image Name Regex should not be empty.");
        }
        try (ComputeServiceContext ctx = ctx(providerName, cloudCredentialsId, endPointUrl, zones, trustAll)) {
            int matchcount = 0;
            Pattern p = Pattern.compile(imageNameRegex);
            try {
                final Set<? extends Image> images = ctx.getComputeService().listImages();
                if (images != null) {
                    for (final Image image : images) {
                        if (p.matcher(image.getName()).matches()) {
                            matchcount++;
                        }
                    }
                } else {
                    return FormValidation.ok("No images available to check against.");
                }
            } catch (Exception ex) {
                return FormValidation.error(
                        "Unable to check the image name regex, please check if the credentials you provided are correct.",
                        ex);
            }
            if (1 == matchcount) {
                return FormValidation.ok("Image name regex matches exactly one image.");
            }
            if (1 < matchcount) {
                return FormValidation.error(
                        "Ambiguous image name regex matches multiple images, please check the value and try again.");
            }
        } catch (PatternSyntaxException ex) {
            return FormValidation.error("Invalid image name regex syntax.");
        }
        return FormValidation.error("Image name regex does not match any image, please check the value and try again.");
    }

    // Delegated here from JCloudsSlaveTemplate
    void fillHardwareIdItems(ListBoxModel m) {
        try (ComputeServiceContext ctx = ctx(providerName, cloudCredentialsId, endPointUrl, zones, trustAll)) {
            List<Hardware> hws = new ArrayList<>(ctx.getComputeService().listHardwareProfiles());
            Collections.sort(hws, new Comparator<Hardware>() {
                @Override
                public int compare(Hardware a, Hardware b) {
                    return a.getId().compareTo(b.getId());
                }
            });
            for (Hardware hardware : hws) {
                m.add(String.format("%s (%s)", hardware.getId(), hardware.getName()), hardware.getId());
            }
        } catch (Exception ex) {
            LOGGER.log(Level.SEVERE, ex.getMessage(), ex);
        }
    }

    // Delegated here from JCloudsSlaveTemplate
    void fillLocationIdItems(ListBoxModel m) {
        try (ComputeServiceContext ctx = ctx(providerName, cloudCredentialsId, endPointUrl, zones, trustAll)) {
            LocationHelper.fillLocations(m, ctx.getComputeService().listAssignableLocations());
        } catch (Exception ex) {
            LOGGER.log(Level.SEVERE, ex.getMessage(), ex);
        }
    }

    /**
     * The capacity used by this cloud: Its instances and its provisionings in flight,
     * each instance counted only once. Supplemental nodes count against the cloud's instance cap,
     * but not against the instance caps of templates.
     */
    static final class Occupancy {
        /** IDs of the running instances per template name. */
        private final Map<String, Set<String>> ids;
        /** Used capacity per template name. */
        private final Map<String, Integer> used = new HashMap<>();
        /** Used capacity of the whole cloud. */
        private int total;

        Occupancy(final Map<String, Set<String>> ids) {
            this.ids = ids;
        }

        /**
         * @param template A template name.
         * @return The capacity used by the template, without supplemental nodes.
         */
        int of(final String template) {
            return used.getOrDefault(template, 0);
        }

        /** @return The capacity used by the whole cloud. */
        int total() {
            return total;
        }

        /**
         * @param template A template name.
         * @return IDs of the running instances of the template.
         */
        Set<String> idsOf(final String template) {
            return ids.getOrDefault(template, Collections.emptySet());
        }

        void add(final String template, final int count) {
            add(template, count, count);
        }

        /**
         * @param template A template name.
         * @param forTemplate The capacity used, which counts against the template's cap.
         * @param forCloud The capacity used, which counts against the cloud's cap.
         */
        void add(final String template, final int forTemplate, final int forCloud) {
            used.merge(template, forTemplate, Integer::sum);
            total += forCloud;
        }
    }

    /**
     * Determines the capacity used by this cloud. Uses a single query of the cloud provider.
     * An instance, which has no agent in Jenkins yet and is not a registered supplemental node,
     * is assigned to a provisioning in flight of its
     * template, if it did not exist when that provisioning was planned. Such an instance is then counted
     * only once. Provisionings without an instance are counted additionally.
     *
     * @return The used capacity.
     */
    Occupancy getOccupancy() {
        final Occupancy ret = new Occupancy(getRunningInstanceIdsByTemplate());
        // Instances, which are known not to belong to a provisioning in flight:
        // agents of this cloud and supplemental nodes started by builds.
        final Set<String> supplementalIds = getSupplementalInstanceIds(name);
        final Set<String> agentIds = new HashSet<>(supplementalIds);
        for (Node n : Jenkins.get().getNodes()) {
            if (n instanceof JCloudsSlave && name.equals(((JCloudsSlave) n).getCloudName())) {
                agentIds.add(((JCloudsSlave) n).getNodeId());
            }
        }
        final Map<String, List<InFlight>> flights = new HashMap<>();
        for (InFlight f : inFlight) {
            flights.computeIfAbsent(f.template, k -> new ArrayList<>()).add(f);
        }
        final Set<String> names = new HashSet<>(ret.ids.keySet());
        names.addAll(flights.keySet());
        for (String t : names) {
            final Set<String> ids = ret.idsOf(t);
            final List<InFlight> tf = flights.getOrDefault(t, Collections.emptyList());
            final Set<String> candidates = new HashSet<>(ids);
            candidates.removeAll(agentIds);
            // The most recently planned provisioning knows the most instances, so it is the most
            // restrictive one and gets an instance first.
            tf.sort(Comparator.comparingLong((InFlight f) -> f.sequence).reversed());
            int matched = 0;
            for (InFlight f : tf) {
                if (null == f.knownIds) {
                    continue;
                }
                final String id = candidates.stream()
                        .filter(c -> !f.knownIds.contains(c))
                        .findFirst()
                        .orElse(null);
                if (null != id) {
                    candidates.remove(id);
                    matched++;
                }
            }
            // Every provisioning in flight counts once, with or without its instance. So the
            // supplemental nodes can be subtracted for the template, without knowing their instances.
            final int forCloud = ids.size() + tf.size() - matched;
            final long supplementals =
                    ids.stream().filter(supplementalIds::contains).count()
                            + tf.stream().filter(f -> f.supplemental).count();
            ret.add(t, forCloud - (int) supplementals, forCloud);
        }
        return ret;
    }

    /**
     * Registers a provisioning in flight.
     *
     * @param tpl The template to be provisioned.
     * @param knownIds IDs of the instances in the template's group right now, or {@code null}, if unknown.
     * @return The registered provisioning. It must be removed with {@link #endFlight}, after its agent
     * has been added to Jenkins or the provisioning has failed.
     */
    private InFlight startFlight(
            final JCloudsSlaveTemplate tpl, @CheckForNull final Set<String> knownIds, final boolean supplemental) {
        final InFlight ret = new InFlight(tpl.name, null == knownIds ? null : new HashSet<>(knownIds), supplemental);
        inFlight.add(ret);
        return ret;
    }

    /**
     * Registers a provisioning in flight outside of a provisioning round, querying the cloud provider
     * for the instances in the template's group. If that fails, the provisioning is registered without
     * them, so it is counted until it ends.
     *
     * @param tpl The template to be provisioned.
     * @param supplemental {@code true} for a supplemental node, which does not count against the
     *                     template's instance cap.
     * @return The registered provisioning. It must be removed with {@link #endFlight}.
     */
    InFlight startFlight(final JCloudsSlaveTemplate tpl, final boolean supplemental) {
        Set<String> knownIds;
        try {
            knownIds = getRunningInstanceIdsByTemplate().getOrDefault(tpl.name, Set.of());
        } catch (RuntimeException e) {
            LOGGER.log(Level.FINE, "Could not list the instances of " + getName(), e);
            knownIds = null;
        }
        return startFlight(tpl, knownIds, supplemental);
    }

    /**
     * Removes a provisioning in flight.
     *
     * @param flight The provisioning.
     */
    void endFlight(final InFlight flight) {
        inFlight.remove(flight);
    }

    /**
     * Finds the first template matching a label, which has not reached its own instance cap.
     *
     * @param label The label to be matched.
     * @param occupancy The used capacity.
     * @return The template or {@code null} if no matching template has capacity left.
     */
    private JCloudsSlaveTemplate getTemplateWithCapacity(final Label label, final Occupancy occupancy) {
        for (JCloudsSlaveTemplate t : templates) {
            if ((label == null || label.matches(t.getLabelSet())) && t.hasCapacity(occupancy.of(t.name))) {
                return t;
            }
        }
        return null;
    }

    /**
     * Frees capacity for a label by terminating idle agents of this cloud, which cannot run builds
     * for that label. The agents idle for the longest time are terminated first. Agents, which are
     * kept forever (negative retention time), are never terminated. The freed capacity is reserved for
     * the label and used by a later provisioning round, after the agents have been terminated. Agents
     * already terminated for the label count as capacity being freed.
     *
     * @param label The label, for which agents are needed.
     * @param needed The number of agents needed.
     * @return The number of agents, which have been marked for termination.
     */
    synchronized int reclaimIdleAgents(@CheckForNull final Label label, final int needed) {
        if (null == label) {
            // Any idle agent could run such a build.
            return 0;
        }
        final List<JCloudsComputer> candidates = new ArrayList<>();
        final Reservation own = reservations().get(label);
        final int freeing = null == own ? 0 : own.agents.size();
        for (Computer c : Jenkins.get().getComputers()) {
            if (c instanceof JCloudsComputer) {
                final JCloudsComputer jc = (JCloudsComputer) c;
                final JCloudsSlave node = jc.getNode();
                if (null == node || !name.equals(node.getCloudName()) || !jc.isIdle() || node.isPendingDelete()) {
                    continue;
                }
                if (jc.isOnline() && !node.isWaitPhoneHome() && jc.getRetentionTime() >= 0 && !label.matches(node)) {
                    candidates.add(jc);
                }
            }
        }
        candidates.sort(Comparator.comparingLong(Computer::getIdleStartMilliseconds));
        int reclaimed = 0;
        for (JCloudsComputer jc : candidates) {
            if (freeing + reclaimed >= needed) {
                break;
            }
            final JCloudsSlave node = jc.getNode();
            if (null == node) {
                continue;
            }
            LOGGER.info(String.format(
                    "Terminating idle agent %s to free capacity of %s for label %s", jc.getName(), getName(), label));
            jc.setTemporaryOfflineCause(OfflineCause.create(Messages._RECLAIMED_CAUSE(label.toString())));
            node.setPendingDelete(true);
            reserve(label, jc.getName());
            Computer.threadPoolForRemoting.submit(() -> {
                jc.deleteSlave(true);
                if (noDelayProvisioning) {
                    // Use the freed capacity without waiting for the next periodic provisioning round.
                    label.nodeProvisioner.suggestReviewNow();
                }
            });
            reclaimed++;
        }
        return reclaimed;
    }

    private Map<Label, Reservation> reservations() {
        if (null == reservations) {
            reservations = new HashMap<>();
        }
        return reservations;
    }

    /**
     * Reserves the capacity of a terminated agent for a label.
     *
     * @param label The label, for which the agent has been terminated.
     * @param agentName The name of the terminated agent.
     */
    private synchronized void reserve(final Label label, final String agentName) {
        final Reservation r = reservations().computeIfAbsent(label, k -> new Reservation());
        r.agents.add(agentName);
        r.expires = System.currentTimeMillis() + RESERVATION_TIMEOUT;
    }

    /**
     * @param agentName The name of a terminated agent.
     * @return {@code true}, if the agent has been removed, so its capacity is actually free.
     */
    private static boolean isGone(final String agentName) {
        return null == Jenkins.get().getNode(agentName);
    }

    /**
     * @param label A label.
     * @return The number of free slots, which are reserved for the label.
     */
    synchronized int getReservedSlots(@CheckForNull final Label label) {
        final Reservation r = null == label ? null : reservations().get(label);
        return null == r
                ? 0
                : (int) r.agents.stream().filter(JCloudsCloud::isGone).count();
    }

    /**
     * @param label A label or {@code null} for builds without a label.
     * @return The number of free slots, which are reserved for other labels.
     */
    private synchronized int getReservedSlotsForOthers(@CheckForNull final Label label) {
        int ret = 0;
        for (Map.Entry<Label, Reservation> e : reservations().entrySet()) {
            if (!e.getKey().equals(label)) {
                ret += (int) e.getValue().agents.stream()
                        .filter(JCloudsCloud::isGone)
                        .count();
            }
        }
        return ret;
    }

    /**
     * Uses one reserved slot of a label, preferring a slot, which is already free.
     *
     * @param label The label, for which an agent has been planned.
     */
    private synchronized void useReservation(@CheckForNull final Label label) {
        final Reservation r = null == label ? null : reservations().get(label);
        if (null != r) {
            final String agent =
                    r.agents.stream().filter(JCloudsCloud::isGone).findFirst().orElse(null);
            r.agents.remove(null == agent ? r.agents.iterator().next() : agent);
            if (r.agents.isEmpty()) {
                reservations().remove(label);
            }
        }
    }

    /**
     * Removes reservations, which are expired or for labels, no queued build is waiting for anymore.
     *
     * @param now The current time in milliseconds.
     */
    synchronized void purgeReservations(final long now) {
        final Queue queue = Jenkins.get().getQueue();
        reservations().entrySet().removeIf(e -> {
            if (e.getValue().expires < now) {
                LOGGER.fine(String.format("Reservation of %s for label %s expired", getName(), e.getKey()));
                return true;
            }
            if (queue.countBuildableItemsFor(e.getKey()) == 0) {
                LOGGER.fine(String.format(
                        "Reservation of %s for label %s ended, no build is waiting", getName(), e.getKey()));
                return true;
            }
            return false;
        });
    }

    /** Result of {@link #checkCapacity}. */
    public enum Capacity {
        /** Another node can be provisioned. */
        OK,
        /** The instance cap of the cloud is reached. */
        CLOUD_CAP_REACHED,
        /** The instance cap of the template is reached. */
        TEMPLATE_CAP_REACHED
    }

    /**
     * Checks, whether another node can be provisioned from a template right now.
     *
     * @param tpl A template of this cloud.
     * @return {@link Capacity#OK} if a node can be provisioned, otherwise which cap is reached.
     */
    public Capacity checkCapacity(final JCloudsSlaveTemplate tpl) {
        final Occupancy occupancy = getOccupancy();
        purgeReservations(System.currentTimeMillis());
        if (occupancy.total() + getReservedSlotsForOthers(null) >= instanceCap) {
            return Capacity.CLOUD_CAP_REACHED;
        }
        if (!tpl.hasCapacity(occupancy.of(tpl.name))) {
            return Capacity.TEMPLATE_CAP_REACHED;
        }
        return Capacity.OK;
    }

    @DataBoundConstructor
    public JCloudsCloud(
            final String profile,
            final String providerName,
            final String cloudCredentialsId,
            final String cloudGlobalKeyId,
            final String endPointUrl,
            final int instanceCap,
            final int retentionTime,
            final int errorRetentionTime,
            final int scriptTimeout,
            final int startTimeout,
            final String zones,
            final String groupPrefix,
            final boolean trustAll,
            final List<JCloudsSlaveTemplate> templates) {
        super(Util.fixEmptyAndTrim(profile));
        this.profile = Util.fixEmptyAndTrim(profile);
        this.providerName = Util.fixEmptyAndTrim(providerName);
        this.identity = null; // Not used anymore, but retained for backward compatibility.
        this.credential = null; // Not used anymore, but retained for backward compatibility.
        this.privateKey = null; // Not used anymore, but retained for backward compatibility.
        this.publicKey = null; // Not used anymore, but retained for backward compatibility.
        this.cloudGlobalKeyId = Util.fixEmptyAndTrim(cloudGlobalKeyId);
        this.cloudCredentialsId = Util.fixEmptyAndTrim(cloudCredentialsId);
        this.endPointUrl = Util.fixEmptyAndTrim(endPointUrl);
        this.instanceCap = instanceCap;
        this.retentionTime = retentionTime;
        this.errorRetentionTime = errorRetentionTime;
        this.scriptTimeout = scriptTimeout;
        this.startTimeout = startTimeout;
        this.templates = null != templates ? new CopyOnWriteArrayList<>(templates) : new CopyOnWriteArrayList<>();
        this.zones = Util.fixEmptyAndTrim(zones);
        this.trustAll = trustAll;
        this.groupPrefix = groupPrefix;
        readResolve();
    }

    protected Object readResolve() {
        if (null == inFlight) {
            inFlight = ConcurrentHashMap.newKeySet();
        }
        for (JCloudsSlaveTemplate tpl : templates) {
            tpl.setCloud(this);
        }
        return this;
    }

    public void addTemplate(JCloudsSlaveTemplate tpl) {
        tpl.setCloud(this);
        templates.add(tpl);
    }

    public void removeTemplate(JCloudsSlaveTemplate tpl) {
        templates.remove(tpl);
    }

    public void replaceTemplate(JCloudsSlaveTemplate from, JCloudsSlaveTemplate to) {
        to.setCloud(this);
        templates.replaceAll(t -> t.equals(from) ? to : t);
    }

    /**
     * Get the retention time in minutes or default value from CloudInstanceDefaults if it is zero.
     * @return The retention time in minutes.
     * @see CloudInstanceDefaults#DEFAULT_INSTANCE_RETENTION_TIME_IN_MINUTES
     */
    public int getRetentionTime() {
        return retentionTime == 0 ? CloudInstanceDefaults.DEFAULT_INSTANCE_RETENTION_TIME_IN_MINUTES : retentionTime;
    }

    /**
     * Get the error retention time: The number of minutes an agent, whose launch has failed, is kept,
     * which gives the administrator an opportunity to investigate why it failed. By default (0), such an
     * agent is removed right away. With -1, it is kept until it is deleted manually.
     * @return The error retention time in minutes.
     * @see CloudInstanceDefaults#DEFAULT_ERROR_RETENTION_TIME_IN_MINUTES
     */
    public int getErrorRetentionTime() {
        return errorRetentionTime;
    }

    private static final Iterable<Module> MODULES = ImmutableSet.<Module>of(
            new SshjSshClientModule(),
            new JDKLoggingModule() {
                @Override
                public org.jclouds.logging.Logger.LoggerFactory createLoggerFactory() {
                    return new ComputeLogger.Factory();
                }
            },
            new JenkinsConfigurationModule());

    private static <A extends Closeable> A api(
            Class<A> apitype, final String provider, final String credId, final Properties overrides) {
        // correct the classloader so that extensions can be found
        Thread.currentThread().setContextClassLoader(Apis.class.getClassLoader());
        CredentialsHelper.setProject(credId, overrides);
        return CredentialsHelper.setCredentials(ContextBuilder.newBuilder(provider), credId)
                .overrides(overrides)
                .modules(MODULES)
                .buildApi(typeToken(apitype));
    }

    private static Properties buildJcloudsOverrides(final String url, final String zones, boolean trustAll) {
        Properties ret = new Properties();
        if (!isNullOrEmpty(url)) {
            ret.setProperty(Constants.PROPERTY_ENDPOINT, url);
        }
        if (trustAll) {
            ret.put(Constants.PROPERTY_TRUST_ALL_CERTS, "true");
            ret.put(Constants.PROPERTY_RELAX_HOSTNAME, "true");
        }
        if (!isNullOrEmpty(zones)) {
            ret.setProperty(LocationConstants.PROPERTY_ZONES, zones);
        }
        return ret;
    }

    static <A extends Closeable> A api(
            Class<A> apitype, final String provider, final String credId, final String url, final String zones) {
        return api(apitype, provider, credId, buildJcloudsOverrides(url, zones, false));
    }

    static <A extends Closeable> A api(
            Class<A> apitype,
            final String provider,
            final String credId,
            final String url,
            final String zones,
            final boolean trustAll) {
        return api(apitype, provider, credId, buildJcloudsOverrides(url, zones, trustAll));
    }

    public <A extends Closeable> A newApi(Class<A> apitype) {
        Properties overrides = buildJcloudsOverrides(endPointUrl, zones, trustAll);
        if (scriptTimeout > 0) {
            overrides.setProperty(ComputeServiceProperties.TIMEOUT_SCRIPT_COMPLETE, String.valueOf(scriptTimeout));
        }
        if (startTimeout > 0) {
            overrides.setProperty(ComputeServiceProperties.TIMEOUT_NODE_RUNNING, String.valueOf(startTimeout));
        }
        return api(apitype, providerName, cloudCredentialsId, overrides);
    }

    private static ComputeServiceContext ctx(final String provider, final String credId, final Properties overrides) {
        // correct the classloader so that extensions can be found
        Thread.currentThread().setContextClassLoader(Apis.class.getClassLoader());
        CredentialsHelper.setProject(credId, overrides);
        return CredentialsHelper.setCredentials(ContextBuilder.newBuilder(provider), credId)
                .overrides(overrides)
                .modules(MODULES)
                .buildView(ComputeServiceContext.class);
    }

    static ComputeServiceContext ctx(final String provider, final String credId, final String url, final String zones) {
        return ctx(provider, credId, buildJcloudsOverrides(url, zones, false));
    }

    static ComputeServiceContext ctx(
            final String provider, final String credId, final String url, final String zones, final boolean trustAll) {
        return ctx(provider, credId, buildJcloudsOverrides(url, zones, trustAll));
    }

    public ComputeService newCompute() {
        Properties overrides = buildJcloudsOverrides(endPointUrl, zones, trustAll);
        if (scriptTimeout > 0) {
            overrides.setProperty(ComputeServiceProperties.TIMEOUT_SCRIPT_COMPLETE, String.valueOf(scriptTimeout));
        }
        if (startTimeout > 0) {
            overrides.setProperty(ComputeServiceProperties.TIMEOUT_NODE_RUNNING, String.valueOf(startTimeout));
        }
        return ctx(providerName, cloudCredentialsId, overrides).getComputeService();
    }

    public ComputeService getCompute() {
        if (this.compute == null) {
            this.compute = newCompute();
        }
        return compute;
    }

    public List<JCloudsSlaveTemplate> getTemplates() {
        return Collections.unmodifiableList(templates);
    }

    public void setTemplates(List<JCloudsSlaveTemplate> newTemplates) {
        if (null != newTemplates) {
            for (JCloudsSlaveTemplate t : newTemplates) {
                t.setCloud(this);
            }
            templates = new CopyOnWriteArrayList<>(newTemplates);
        } else {
            templates = new CopyOnWriteArrayList<>();
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Collection<NodeProvisioner.PlannedNode> provision(Cloud.CloudState state, int excessWorkload) {
        final Label label = state.getLabel();
        List<PlannedNode> plannedNodeList = new ArrayList<PlannedNode>();
        Occupancy occupancy = null;
        purgeReservations(System.currentTimeMillis());

        while (excessWorkload > 0
                && !Jenkins.get().isQuietingDown()
                && !Jenkins.get().isTerminating()) {

            if (null == occupancy) {
                occupancy = getOccupancy();
            }
            // Capacity freed for other labels is reserved for them.
            final int reservedForOthers = getReservedSlotsForOthers(label);
            if (occupancy.total() + reservedForOthers >= instanceCap) {
                LOGGER.info(String.format(
                        "Instance cap of %s reached while adding capacity for label %s%s",
                        getName(),
                        (label != null) ? label.toString() : "null",
                        reservedForOthers > 0
                                ? String.format(" (%d slots reserved for other labels)", reservedForOthers)
                                : ""));
                if (reclaimIdleAgents) {
                    final JCloudsSlaveTemplate wanted = getTemplateWithCapacity(label, occupancy);
                    if (null != wanted) {
                        final int perNode = Math.max(1, wanted.getNumExecutors());
                        reclaimIdleAgents(label, (excessWorkload + perNode - 1) / perNode);
                    }
                }
                break; // maxed out
            }
            final JCloudsSlaveTemplate tpl = getTemplateWithCapacity(label, occupancy);
            if (null == tpl) {
                LOGGER.info(String.format(
                        "Instance cap of all templates in %s reached while adding capacity for label %s",
                        getName(), (label != null) ? label.toString() : "null"));
                break; // all matching templates maxed out
            }
            // Planned nodes are in flight from now on, until their agent is added to Jenkins.
            final InFlight flight = startFlight(tpl, occupancy.idsOf(tpl.name), false);
            occupancy.add(tpl.name, 1);
            useReservation(label);

            final ProvisioningActivity.Id provisioningId = new ProvisioningActivity.Id(this.name, tpl.name);

            final Future<Node> future;
            try {
                future = Computer.threadPoolForRemoting.submit(new Callable<Node>() {
                    public Node call() throws Exception {
                        // TODO: record the output somewhere
                        JCloudsSlave jcloudsSlave;
                        try {
                            jcloudsSlave = tpl.provisionSlave(StreamTaskListener.fromStdout(), provisioningId);
                            // Once added, the agent's instance is counted as running.
                            Jenkins.get().addNode(jcloudsSlave);
                        } finally {
                            endFlight(flight);
                        }

                        /* Cloud instances may have a long init script. If we declare the provisioning complete by returning
                        without the connect operation, NodeProvisioner may decide that it still wants one more instance,
                        because it sees that (1) all the slaves are offline (because it's still being launched) and (2)
                        there's no capacity provisioned yet. Deferring the completion of provisioning until the launch goes
                        successful prevents this problem.  */
                        ensureLaunched(jcloudsSlave);
                        return jcloudsSlave;
                    }
                });
            } catch (RuntimeException e) {
                endFlight(flight);
                throw e;
            }
            plannedNodeList.add(new TrackedPlannedNode(provisioningId, tpl.getNumExecutors(), future));
            excessWorkload -= tpl.getNumExecutors();
        }
        return plannedNodeList;
    }

    private void ensureLaunched(JCloudsSlave jcloudsSlave) throws InterruptedException, ExecutionException {
        jcloudsSlave.waitForPhoneHome(null);
        Integer launchTimeoutSec = 5 * 60;
        Computer computer = jcloudsSlave.toComputer();
        long startMoment = System.currentTimeMillis();
        while (null != computer && computer.isOffline()) {
            if (computer.getOfflineCauseReason().equals(CliMessages.ONE_OFF_CAUSE.getText())) {
                break;
            }
            try {
                LOGGER.info(String.format("Agent %s not connected yet", jcloudsSlave.getDisplayName()));
                computer.connect(false).get();
                Thread.sleep(5000l);
            } catch (InterruptedException | ExecutionException e) {
                String msg = e.getMessage();
                if (null != msg && msg.contains("NULL agent")) {
                    throw new ExecutionException(new Throwable(msg));
                }
                LOGGER.warning(String.format("Error while launching %s: %s", jcloudsSlave.getDisplayName(), e));
            }

            if ((System.currentTimeMillis() - startMoment) > 1000l * launchTimeoutSec) {
                String msg = String.format(
                        "Failed to connect to %s within %d sec.", jcloudsSlave.getDisplayName(), launchTimeoutSec);
                LOGGER.warning(msg);
                throw new ExecutionException(new Throwable(msg));
            }
        }
    }

    @Override
    public boolean canProvision(final Cloud.CloudState state) {
        return getTemplate(state.getLabel()) != null;
    }

    public JCloudsSlaveTemplate getTemplate(String name) {
        for (JCloudsSlaveTemplate t : templates) if (t.name.equals(name)) return t;
        return null;
    }

    /**
     * Gets {@link jenkins.plugins.jclouds.compute.JCloudsSlaveTemplate} that has the matching {@link Label}.
     * @param label The label to be matched.
     * @return The slave template or {@code null} if the specified label did not match.
     */
    JCloudsSlaveTemplate getTemplate(Label label) {
        for (JCloudsSlaveTemplate t : templates) if (label == null || label.matches(t.getLabelSet())) return t;
        return null;
    }

    @Restricted(NoExternalUse.class) // jelly
    public JCloudsSlaveTemplate.DescriptorImpl getTemplateDescriptor() {
        return (JCloudsSlaveTemplate.DescriptorImpl) Jenkins.get().getDescriptorOrDie(JCloudsSlaveTemplate.class);
    }

    private String checkNewTemplateName(String name) {
        String ret = Util.fixEmptyAndTrim(name);
        if (null == ret) {
            throw new Failure("New template name must not be empty");
        }
        if (null != getTemplate(ret)) {
            throw new Failure("A template named " + ret + " already exists");
        }
        return ret;
    }

    @POST
    public void doReorder(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException {
        Jenkins j = Jenkins.get();
        j.checkPermission(Jenkins.ADMINISTER);
        var names = req.getParameterValues("name");
        if (names == null) {
            throw new Failure("No template names given");
        }
        var namesList = Arrays.asList(names);
        var ntpls = new ArrayList<>(templates);
        ntpls.sort(Comparator.comparingInt(tpl -> getIndexOf(namesList, tpl)));
        setTemplates(ntpls);
        j.save();
        rsp.sendRedirect2("templates");
    }

    private static int getIndexOf(List<String> namesList, JCloudsSlaveTemplate tpl) {
        var i = namesList.indexOf(tpl.name);
        return i == -1 ? Integer.MAX_VALUE : i;
    }

    @POST
    public synchronized void doCreate(
            StaplerRequest2 req,
            StaplerResponse2 rsp,
            @QueryParameter String name,
            @QueryParameter String mode,
            @QueryParameter String from)
            throws IOException, ServletException {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        if (mode != null && mode.equals("on")) {
            name = checkNewTemplateName(name);
            from = Util.fixEmptyAndTrim(from);
            if (null == from) {
                throw new Failure("No source template was specified");
            }
            JCloudsSlaveTemplate fromTpl = getTemplate(from);
            String xml = Jenkins.XSTREAM.toXML(fromTpl);
            // Not great, but template name is final
            xml = xml.replaceFirst("<name>.*</name>", "<name>" + name + "</name>");
            JCloudsSlaveTemplate tplTo = (JCloudsSlaveTemplate) Jenkins.XSTREAM.fromXML(xml);
            addTemplate(tplTo);
            // send the browser to the config page
            rsp.sendRedirect2(Functions.getNearestAncestorUrl(req, this) + "/" + tplTo.getUrl());
        } else {
            handleNewSlaveTemplatePage(name, req, rsp);
        }
    }

    @POST
    public HttpResponse doDoCreate(StaplerRequest2 req) throws Descriptor.FormException, IOException, ServletException {
        Jenkins j = Jenkins.get();
        j.checkPermission(Jenkins.ADMINISTER);
        JCloudsSlaveTemplate tpl = getTemplateDescriptor().newInstance(req, req.getSubmittedForm());
        if (null == Util.fixEmptyAndTrim(tpl.name)) {
            throw new Descriptor.FormException("Template name is mandatory", "templateName");
        }
        if (null != getTemplate(tpl.name)) {
            throw new Descriptor.FormException("Agent template name must be unique", "templateName");
        }
        addTemplate(tpl);
        j.save();
        // Back to templates
        return FormApply.success("templates");
    }

    private void handleNewSlaveTemplatePage(String name, StaplerRequest2 req, StaplerResponse2 rsp)
            throws IOException, ServletException {
        name = checkNewTemplateName(name);
        JSONObject formData = req.getSubmittedForm();
        formData.put("name", name);
        formData.remove("mode");
        req.setAttribute("instance", formData);
        req.getView(this, "_new.jelly").forward(req, rsp);
    }

    @Override
    public Cloud reconfigure(@NonNull StaplerRequest2 req, JSONObject form) throws Descriptor.FormException {
        // cloud configuration does not contain templates anymore, so just keep existing ones.
        var newInstance = (JCloudsCloud) super.reconfigure(req, form);
        newInstance.setTemplates(templates);
        return newInstance;
    }

    /**
     * Provisions a new node from supplied template.
     * <p>
     * This runs outside of {@link hudson.slaves.NodeProvisioner}, so the provisioning
     * activity must be reported to the cloud-stats plugin explicitly. Otherwise, every
     * later lifecycle event of the node logs "No activity tracked for ...".
     *
     * @param t The template to be used.
     */
    public JCloudsSlave doProvisionFromTemplate(final JCloudsSlaveTemplate t) throws IOException {
        final StringWriter sw = new StringWriter();
        final StreamTaskListener listener = new StreamTaskListener(sw);
        final ProvisioningActivity.Id provisioningId = new ProvisioningActivity.Id(this.name, t.name);
        final CloudStatistics.ProvisioningListener stats = CloudStatistics.ProvisioningListener.get();
        stats.onStarted(provisioningId);
        final InFlight flight = startFlight(t, false);
        try {
            final JCloudsSlave node;
            try {
                node = t.provisionSlave(listener, provisioningId);
            } catch (IOException | RuntimeException e) {
                stats.onFailure(provisioningId, e);
                throw e;
            }
            // cloud-stats expects onComplete before the node is added to Jenkins
            stats.onComplete(provisioningId, node);
            Jenkins.get().addNode(node);
            return node;
        } finally {
            endFlight(flight);
        }
    }

    /**
     * Provisions a new node manually (by clicking a button in the computer list).
     *
     * @param req  {@link StaplerRequest2}.
     * @param rsp  {@link StaplerResponse2}.
     * @param tplname Name of the template to provision.
     * @throws ServletException if an error occurs.
     * @throws IOException if an error occurs.
     * @throws Descriptor.FormException if the form does not validate.
     */
    @POST
    public void doProvision(StaplerRequest2 req, StaplerResponse2 rsp, @QueryParameter String tplname)
            throws ServletException, IOException, Descriptor.FormException {
        checkPermission(PROVISION);
        if (tplname == null) {
            sendError("The agent template name query parameter is missing", req, rsp);
            return;
        }
        JCloudsSlaveTemplate t = getTemplate(tplname);
        if (t == null) {
            sendError("No such agent template with name : " + tplname, req, rsp);
            return;
        }

        final Capacity capacity = checkCapacity(t);
        if (capacity == Capacity.OK) {
            JCloudsSlave node = doProvisionFromTemplate(t);
            rsp.sendRedirect2(req.getContextPath() + "/computer/" + node.getNodeName());
        } else if (capacity == Capacity.CLOUD_CAP_REACHED) {
            sendError(String.format("Instance cap of %s reached", getName()), req, rsp);
        } else {
            sendError(String.format("Instance cap of template %s in %s reached", t.name, getName()), req, rsp);
        }
    }

    /**
     * Determine how many nodes are currently running for this cloud.
     * @return number of running nodes.
     */
    public int getRunningNodesCount() {
        return getRunningNodesCountByTemplate().values().stream()
                .mapToInt(Integer::intValue)
                .sum();
    }

    /**
     * Determine how many nodes are currently running for each template of this cloud.
     * Uses a single query of the cloud provider.
     * @return number of running nodes per template name. Templates without running nodes are missing.
     */
    public Map<String, Integer> getRunningNodesCountByTemplate() {
        final Map<String, Integer> ret = new HashMap<>();
        getRunningInstanceIdsByTemplate().forEach((t, ids) -> ret.put(t, ids.size()));
        return ret;
    }

    /**
     * Determine the IDs of the instances currently running for each template of this cloud.
     * Uses a single query of the cloud provider.
     * @return IDs of the running instances per template name. Templates without running instances are missing.
     */
    Map<String, Set<String>> getRunningInstanceIdsByTemplate() {
        final Map<String, Set<String>> ret = new HashMap<>();

        for (ComputeMetadata cm : getCompute().listNodes()) {
            if (NodeMetadata.class.isInstance(cm)) {
                NodeMetadata nm = (NodeMetadata) cm;
                String nodeGroup = removeGroupPrefix(nm.getGroup());

                if (getTemplate(nodeGroup) != null
                        && !nm.getStatus().equals(NodeMetadata.Status.SUSPENDED)
                        && !nm.getStatus().equals(NodeMetadata.Status.TERMINATED)) {
                    ret.computeIfAbsent(nodeGroup, k -> new HashSet<>()).add(nm.getId());
                }
            }
        }
        return ret;
    }

    void registerPhoneHomeMonitor(final PhoneHomeMonitor monitor) {
        if (null == monitor) {
            throw new IllegalArgumentException("monitor may not be null");
        }
        if (null == phms) {
            phms = new CopyOnWriteArrayList<>();
        }
        phms.add(monitor);
    }

    public void unregisterPhoneHomeMonitor(final PhoneHomeMonitor monitor) {
        if (null == monitor) {
            throw new IllegalArgumentException("monitor may not be null");
        }
        if (null != phms) {
            phms.remove(monitor);
        }
    }

    public boolean phoneHomeNotify(final String name) {
        if (null != phms) {
            for (final PhoneHomeMonitor monitor : phms) {
                if (monitor.ring(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final Set<String> CONFIRMED_GZIP_SUPPORTERS =
            ImmutableSet.<String>of("aws-ec2", "openstack-nova", "openstack-nova-ec2");

    public boolean allowGzippedUserData() {
        return !isNullOrEmpty(providerName) && CONFIRMED_GZIP_SUPPORTERS.contains(providerName);
    }

    @Extension
    public static class DescriptorImpl extends Descriptor<Cloud> {

        static boolean needSave = false;

        /**
         * Human readable name of this kind of configurable object.
         * @return The human readable name of this object.
         */
        @NonNull
        @Override
        public String getDisplayName() {
            return "Cloud (JClouds)";
        }

        @POST
        public FormValidation doTestConnection(
                @QueryParameter String providerName,
                @QueryParameter String cloudCredentialsId,
                @QueryParameter String cloudGlobalKeyId,
                @QueryParameter String endPointUrl,
                @QueryParameter String zones,
                @QueryParameter boolean trustAll)
                throws IOException {

            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            if (null == Util.fixEmptyAndTrim(cloudCredentialsId)) {
                return FormValidation.error("Cloud credentials not specified.");
            }
            if (null == Util.fixEmptyAndTrim(cloudGlobalKeyId)) {
                return FormValidation.error("Cloud RSA key is not specified.");
            }

            // Remove empty text/whitespace from the fields.
            providerName = Util.fixEmptyAndTrim(providerName);
            endPointUrl = Util.fixEmptyAndTrim(endPointUrl);
            zones = Util.fixEmptyAndTrim(zones);

            FormValidation result = FormValidation.ok("Connection succeeded!");
            try (ComputeServiceContext ctx = ctx(providerName, cloudCredentialsId, endPointUrl, zones, trustAll)) {
                ctx.getComputeService().listNodes();
            } catch (Exception ex) {
                result = FormValidation.error(
                        "Cannot connect to specified cloud, please check the credentials: " + ex.getMessage());
            }
            return result;
        }

        @POST
        public FormValidation doCheckCloudGlobalKeyId(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            FormValidation ret = FormValidation.validateRequired(value);
            if (ret.equals(FormValidation.ok())) {
                StandardUsernameCredentials suc = CredentialsHelper.getCredentialsById(value);
                if (null == suc) {
                    ret = FormValidation.error("Credentials with id %s not found", value);
                } else if (!CredentialsHelper.isRSACredential(value)) {
                    ret = FormValidation.error("Not an RSA SSH key credential");
                }
            }
            return ret;
        }

        ImmutableSortedSet<String> getAllProviders() {
            // correct the classloader so that jclouds extensions can be found
            Thread.currentThread().setContextClassLoader(Apis.class.getClassLoader());
            // TODO: apis need endpoints, providers don't; do something smarter
            // with this stuff :)
            Builder<String> builder = ImmutableSet.<String>builder();
            builder.addAll(Iterables.transform(Apis.viewableAs(ComputeServiceContext.class), Apis.idFunction()));
            builder.addAll(
                    Iterables.transform(Providers.viewableAs(ComputeServiceContext.class), Providers.idFunction()));
            return ImmutableSortedSet.copyOf(builder.build());
        }

        public String defaultProviderName() {
            return getAllProviders().first();
        }

        @POST
        public ListBoxModel doFillProviderNameItems() {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            ListBoxModel m = new ListBoxModel();
            for (final String supportedProvider : getAllProviders()) {
                // docker is not really usable with jclouds (yet?). Too many semantic differences.
                if (!"stub".equals(supportedProvider) && !"docker".equals(supportedProvider)) {
                    m.add(supportedProvider, supportedProvider);
                }
            }
            return m;
        }

        @POST
        public ListBoxModel doFillCloudCredentialsIdItems(
                @AncestorInPath ItemGroup context, @QueryParameter String currentValue) {
            if (!(context instanceof AccessControlled ? (AccessControlled) context : Jenkins.get())
                    .hasPermission(Computer.CONFIGURE)) {
                return new StandardUsernameListBoxModel().includeCurrentValue(currentValue);
            }
            return new StandardUsernameListBoxModel()
                    .includeAs(ACL.SYSTEM2, context, StandardUsernameCredentials.class)
                    .includeCurrentValue(currentValue);
        }

        @POST
        public ListBoxModel doFillCloudGlobalKeyIdItems(
                @AncestorInPath ItemGroup context, @QueryParameter String currentValue) {
            if (!(context instanceof AccessControlled ? (AccessControlled) context : Jenkins.get())
                    .hasPermission(Computer.CONFIGURE)) {
                return new StandardUsernameListBoxModel().includeCurrentValue(currentValue);
            }
            return new StandardUsernameListBoxModel()
                    .includeAs(ACL.SYSTEM2, context, SSHUserPrivateKey.class)
                    .includeCurrentValue(currentValue);
        }

        @POST
        public ComboBoxModel doFillCopyNewTemplateFromItems(@RelativePath("..") @QueryParameter String cloudName) {
            ComboBoxModel m = new ComboBoxModel();
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            JCloudsCloud c = getByName(cloudName);
            if (null != c) {
                for (JCloudsSlaveTemplate tpl : c.getTemplates()) {
                    m.add(tpl.name);
                }
            }
            return m;
        }

        @POST
        public FormValidation doCheckNewTemplateName(@QueryParameter String cloudName, @QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            JCloudsCloud c = getByName(cloudName);
            if (null != c && null != c.getTemplate(value)) {
                return FormValidation.error("A template named " + value + " already exists");
            }
            return FormValidation.validateRequired(value);
        }

        @POST
        public FormValidation doCheckProfile(@QueryParameter String initialName, @QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            try {
                Jenkins.checkGoodName(value);
            } catch (Failure x) {
                return FormValidation.error(x.getMessage());
            }
            if (!initialName.equals(value) && null != Jenkins.get().clouds.getByName(value)) {
                return FormValidation.error("A cloud named " + value + " already exists");
            }
            return FormValidation.validateRequired(value);
        }

        @POST
        public FormValidation doCheckProviderName(@QueryParameter String value) {
            return FormValidation.validateRequired(value);
        }

        @POST
        public FormValidation doCheckInstanceCap(@QueryParameter String value) {
            return FormValidation.validatePositiveInteger(value);
        }

        @POST
        public FormValidation doCheckRetentionTime(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            int n;
            try {
                n = Integer.parseInt(value);
            } catch (NumberFormatException e) {
                return FormValidation.error("Not a number");
            }
            if (n >= -1) {
                return FormValidation.ok();
            }
            return FormValidation.error("Number must be >= -1");
        }

        @POST
        public FormValidation doCheckScriptTimeout(@QueryParameter String value) {
            return FormValidation.validatePositiveInteger(value);
        }

        @POST
        public FormValidation doCheckStartTimeout(@QueryParameter String value) {
            return FormValidation.validatePositiveInteger(value);
        }

        @POST
        public FormValidation doCheckEndPointUrl(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            if (!value.isEmpty() && !value.startsWith("http://") && !value.startsWith("https://")) {
                return FormValidation.error("The endpoint must be a http(s) URL");
            }
            return FormValidation.ok();
        }

        @POST
        public FormValidation doCheckGroupPrefix(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            if (!value.matches("^[a-z0-9]*$")) {
                return FormValidation.error("The group prefix may contain lowercase letters and numbers only.");
            }
            return FormValidation.ok();
        }

        @Initializer(after = InitMilestone.JOB_LOADED)
        public static void completed() throws IOException {
            if (needSave) {
                needSave = false;
                LOGGER.info(">>>>>> auto-saving migrated config data...");
                Jenkins.get().save();
            }
        }
    }

    @Restricted(DoNotUse.class)
    public static class ConverterImpl extends XStream2.PassthruConverter<JCloudsCloud> {

        static final Logger LOGGER = Logger.getLogger(ConverterImpl.class.getName());

        public ConverterImpl(XStream2 xstream) {
            super(xstream);
        }

        @Override
        protected void callback(JCloudsCloud c, UnmarshallingContext context) {
            boolean any = false;
            if (isNullOrEmpty(c.getCloudGlobalKeyId()) && !isNullOrEmpty(c.privateKey)) {
                LOGGER.info("Upgrading config data: cloud global key -> via credentials plugin");
                c.setCloudGlobalKeyId(convertCloudPrivateKey(c.name, c.privateKey));
                any = true;
            }
            if (isNullOrEmpty(c.getCloudCredentialsId()) && !isNullOrEmpty(c.identity)) {
                LOGGER.info("Upgrading config data: cloud credentals -> via credentials plugin");
                final String description = "JClouds cloud " + c.name + " - auto-migrated";
                c.setCloudCredentialsId(CredentialsHelper.convertCredentials(description, c.identity, c.credential));
                any = true;
            }
            for (JCloudsSlaveTemplate t : c.templates) {
                if (t.upgrade()) {
                    any = true;
                }
            }
            if (any) {
                LOGGER.info(String.format(">>>>>> cloud %s needs saving migrated config data", c.name));
                ((JCloudsCloud.DescriptorImpl) c.getDescriptor()).needSave = true;
            }
        }

        /**
         * Converts the old privateKey into a new ssh-credential-plugin record.
         * The name of this cloud instance is used as username.
         * @param name The name of the JCloudsCloud.
         * @param privateKey The old privateKey.
         * @return The Id of the newly created  ssh-credential-plugin record.
         */
        private String convertCloudPrivateKey(final String name, final String privateKey) {
            final String description = "JClouds cloud " + name + " - auto-migrated";
            StandardUsernameCredentials u = new BasicSSHUserPrivateKey(
                    CredentialsScope.SYSTEM,
                    null,
                    "Global key",
                    new BasicSSHUserPrivateKey.DirectEntryPrivateKeySource(privateKey),
                    null,
                    description);
            try {
                return CredentialsHelper.storeCredentials(u);
            } catch (IOException e) {
                LOGGER.warning(String.format("Error while migrating privateKey: %s", e.getMessage()));
            }
            return null;
        }
    }

    private static final ConcurrentMap<Run<?, ?>, List<RunningNode>> supplementalsToCheck = new ConcurrentHashMap<>();

    static void cleanupSupplementalNodes() {
        for (Map.Entry<Run<?, ?>, List<RunningNode>> entry : supplementalsToCheck.entrySet()) {
            Result result = entry.getKey().getResult();
            if (null != result && result == Result.ABORTED) {
                LOGGER.info("job \"" + entry.getKey().getFullDisplayName()
                        + "\"was aborted, cleaning up supplemental nodes");
                for (RunningNode rn : entry.getValue()) {
                    JCloudsCloud c = getByName(rn.getCloudName());
                    if (null != c) {
                        if (rn.getShouldSuspend()) {
                            try {
                                LOGGER.info("Suspending supplemental node: " + rn.getNodeName());
                                c.getCompute().suspendNodesMatching(new Predicate<NodeMetadata>() {
                                    public boolean apply(NodeMetadata input) {
                                        return null != input && input.getId().equals(rn.getNodeId());
                                    }
                                });
                                continue;
                            } catch (UnsupportedOperationException e) {
                                LOGGER.warning("Suspend unsupported on cloud: " + c.name);
                            }
                        }
                        LOGGER.info("Destroying supplemental node: " + rn.getNodeName());
                        c.getCompute().destroyNodesMatching(new Predicate<NodeMetadata>() {
                            public boolean apply(NodeMetadata input) {
                                return null != input && input.getId().equals(rn.getNodeId());
                            }
                        });
                    }
                }
                supplementalsToCheck.remove(entry.getKey());
            }
        }
    }

    /**
     * Publish metadata for supplemental nodes.
     *
     * @param nodes The supplemental nodes to be modified.
     */
    static synchronized void publishMetadata(Iterable<RunningNode> nodes, Map<String, String> data, String indexName) {
        int idx = 0;
        for (RunningNode rn : nodes) {
            String nid = rn.getNodeId();
            String msg = "Publishing metadata to supplemental node " + nid;
            if (!indexName.isEmpty()) {
                data.put(indexName, String.valueOf(idx++));
            }
            MetaDataPublisher mdp = new MetaDataPublisher(getByName(rn.getCloudName()));
            mdp.publish(nid, msg, data);
        }
    }

    /**
     * Register supplemental nodes of a build for a periodical cleanup if the build has been aborted.
     *
     * @param build The build that lounched the nodes.
     * @param nodes The supplemental nodes to be cleaned up
     */
    static synchronized void registerSupplementalCleanup(Run<?, ?> build, Iterable<RunningNode> nodes) {
        LOGGER.fine("Registering build \"" + build.getFullDisplayName() + "\" for cleanup");
        List<RunningNode> newList = new ArrayList<>();
        for (RunningNode rn : nodes) {
            newList.add(rn);
        }
        if (!newList.isEmpty()) {
            List<RunningNode> oldList = supplementalsToCheck.getOrDefault(build, new ArrayList<>());
            oldList.addAll(newList);
            supplementalsToCheck.put(build, oldList);
        }
    }

    /**
     * @param cloudName The name of a cloud.
     * @return IDs of the instances of supplemental nodes of running builds in that cloud.
     */
    static synchronized Set<String> getSupplementalInstanceIds(final String cloudName) {
        final Set<String> ret = new HashSet<>();
        for (List<RunningNode> nodes : supplementalsToCheck.values()) {
            for (RunningNode rn : nodes) {
                if (cloudName.equals(rn.getCloudName()) && null != rn.getNodeId()) {
                    ret.add(rn.getNodeId());
                }
            }
        }
        return ret;
    }

    static void unregisterSupplementalCleanup(Run<?, ?> build) {
        LOGGER.fine("Unregistering build \"" + build.getFullDisplayName() + "\" from cleanup");
        supplementalsToCheck.remove(build);
    }

    static boolean isNullOrEmpty(final String value) {
        return null == Util.fixEmptyAndTrim(value);
    }
}
