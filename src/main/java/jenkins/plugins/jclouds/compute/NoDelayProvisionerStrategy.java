/*
 * Copyright 2026 Fritz Elfert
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

import hudson.Extension;
import hudson.model.Computer;
import hudson.model.Label;
import hudson.model.LoadStatistics;
import hudson.model.Queue;
import hudson.model.queue.QueueListener;
import hudson.slaves.Cloud;
import hudson.slaves.CloudProvisioningListener;
import hudson.slaves.NodeProvisioner;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jenkins.util.SystemProperties;
import jenkins.util.Timer;

/**
 * Provisions agents of jclouds clouds, which have "Provision agents without delay" enabled, as soon as builds
 * are waiting for them.
 *
 * <p>Jenkins' standard strategy uses moving averages of the queue length and the available executors,
 * so it requests more agents only gradually. This strategy compares the current queue length with the
 * current capacity instead and requests the missing agents at once. Clouds are consulted in their
 * configured order, or in random order, if the system property
 * {@code jenkins.plugins.jclouds.compute.NoDelayProvisionerStrategy.shuffleClouds} is {@code true}.
 * If they cannot cover the demand, the remaining strategies are consulted as usual.
 *
 * <p>Based on {@code NoDelayProvisionerStrategy} of the Kubernetes plugin (Apache License 2.0).
 *
 * @author <a href="mailto:root@junwuhui.cn">runzexia</a>
 */
@Extension(ordinal = 100)
public class NoDelayProvisionerStrategy extends NodeProvisioner.Strategy {

    private static final Logger LOGGER = Logger.getLogger(NoDelayProvisionerStrategy.class.getName());

    /** System property, which spreads the load over the clouds by consulting them in random order. */
    static final String SHUFFLE_CLOUDS = NoDelayProvisionerStrategy.class.getName() + ".shuffleClouds";

    @Override
    public NodeProvisioner.StrategyDecision apply(final NodeProvisioner.StrategyState state) {
        final Label label = state.getLabel();
        final LoadStatistics.LoadStatisticsSnapshot snapshot = state.getSnapshot();
        int availableCapacity = snapshot.getAvailableExecutors() // idle executors
                + snapshot.getConnectingExecutors() // executors of agents, which are connecting
                + state.getPlannedCapacitySnapshot() // planned in previous rounds
                + state.getAdditionalPlannedCapacity(); // planned by previous strategies in this round
        final int previousCapacity = availableCapacity;
        final int currentDemand = snapshot.getQueueLength();
        LOGGER.log(Level.FINE, "Label {0}: available capacity={1}, current demand={2}", new Object[] {
            label, availableCapacity, currentDemand
        });
        if (availableCapacity < currentDemand) {
            final Cloud.CloudState cloudState = new Cloud.CloudState(label, state.getAdditionalPlannedCapacity());
            final List<Cloud> clouds = new ArrayList<>(Jenkins.get().clouds);
            if (SystemProperties.getBoolean(SHUFFLE_CLOUDS)) {
                Collections.shuffle(clouds);
            }
            searchClouds:
            for (Cloud c : clouds) {
                if (!(c instanceof JCloudsCloud cloud) || !cloud.isNoDelayProvisioning()) {
                    continue;
                }
                if (!cloud.canProvision(cloudState)) {
                    continue;
                }
                final int workload = currentDemand - availableCapacity;
                for (CloudProvisioningListener cl : CloudProvisioningListener.all()) {
                    if (null != cl.canProvision(cloud, cloudState, workload)) {
                        continue searchClouds;
                    }
                }
                final Collection<NodeProvisioner.PlannedNode> planned = cloud.provision(cloudState, workload);
                fireOnStarted(cloud, label, planned);
                state.recordPendingLaunches(planned);
                for (NodeProvisioner.PlannedNode p : planned) {
                    availableCapacity += p.numExecutors;
                }
                LOGGER.log(Level.FINE, "Label {0}: planned {1} agents in {2}, available capacity={3}", new Object[] {
                    label, planned.size(), cloud.getName(), availableCapacity
                });
                if (availableCapacity >= currentDemand) {
                    break;
                }
            }
        }
        if (availableCapacity > previousCapacity && null != label) {
            // Review again soon, so further demand is handled without waiting for the next periodic round.
            Timer.get().schedule(label.nodeProvisioner::suggestReviewNow, 1L, TimeUnit.SECONDS);
        }
        if (availableCapacity >= currentDemand) {
            return NodeProvisioner.StrategyDecision.PROVISIONING_COMPLETED;
        }
        return NodeProvisioner.StrategyDecision.CONSULT_REMAINING_STRATEGIES;
    }

    private static void fireOnStarted(
            final Cloud cloud, final Label label, final Collection<NodeProvisioner.PlannedNode> planned) {
        for (CloudProvisioningListener cl : CloudProvisioningListener.all()) {
            try {
                cl.onStarted(cloud, label, planned);
            } catch (Error e) {
                throw e;
            } catch (Throwable e) {
                LOGGER.log(Level.SEVERE, "Unexpected exception in onStarted() of " + cl + " for label " + label, e);
            }
        }
    }

    /**
     * Starts a provisioning round as soon as a build, which a jclouds cloud with "Provision agents without delay"
     * could serve, becomes buildable.
     */
    @Extension
    public static class FastProvisioning extends QueueListener {

        @Override
        public void onEnterBuildable(final Queue.BuildableItem item) {
            final Jenkins jenkins = Jenkins.get();
            final Label label = item.getAssignedLabel();
            final Cloud.CloudState state = new Cloud.CloudState(label, 0);
            for (Cloud c : jenkins.clouds) {
                if (c instanceof JCloudsCloud cloud && cloud.isNoDelayProvisioning() && cloud.canProvision(state)) {
                    final NodeProvisioner provisioner =
                            null == label ? jenkins.unlabeledNodeProvisioner : label.nodeProvisioner;
                    // This is called while the queue is being updated, before the build becomes visible to
                    // provisioning. A review started now could miss it, so start it after the update, which
                    // holds the queue lock.
                    Computer.threadPoolForRemoting.submit(() -> Queue.withLock(provisioner::suggestReviewNow));
                    return;
                }
            }
        }
    }
}
