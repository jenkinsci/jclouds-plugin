package jenkins.plugins.jclouds.blobstore;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.tasks.BuildStepMonitor;
import hudson.util.OneShotEvent;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * JENKINS-46001: With concurrent builds enabled, a newer build must not wait in the
 * "Publish artifacts to JClouds BlobStore" step until an older build has passed it.
 */
@WithJenkins
class BlobStorePublisherConcurrencyTest {

    @Test
    void testMonitorService() {
        BlobStorePublisher publisher = new BlobStorePublisher("nonexisting", Collections.emptyList());
        assertThat(publisher.getRequiredMonitorService(), is(BuildStepMonitor.NONE));
    }

    @Test
    void testConcurrentBuildsDoNotWaitForEachOther(JenkinsRule j) throws Exception {
        final OneShotEvent firstBuildStarted = new OneShotEvent();
        final OneShotEvent releaseFirstBuild = new OneShotEvent();

        FreeStyleProject p = j.createFreeStyleProject();
        p.setConcurrentBuild(true);
        j.jenkins.setNumExecutors(2);
        p.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws InterruptedException {
                if (build.getNumber() == 1) {
                    firstBuildStarted.signal();
                    releaseFirstBuild.block();
                }
                return true;
            }
        });
        // No profile with that name exists, so the publisher returns at once.
        p.getPublishersList().add(new BlobStorePublisher("nonexisting", Collections.emptyList()));

        FreeStyleBuild first = p.scheduleBuild2(0).waitForStart();
        firstBuildStarted.block(TimeUnit.SECONDS.toMillis(30));

        try {
            FreeStyleBuild second = p.scheduleBuild2(0).get(60, TimeUnit.SECONDS);
            assertThat(second.getNumber(), equalTo(2));
            assertThat(first.isBuilding(), is(true));
            assertThat(JenkinsRule.getLog(second), not(containsString("waiting for a checkpoint")));
            assertThat(JenkinsRule.getLog(second), containsString("No BlobStore profile is configured."));
        } finally {
            releaseFirstBuild.signal();
        }
        j.waitForCompletion(first);
    }
}
