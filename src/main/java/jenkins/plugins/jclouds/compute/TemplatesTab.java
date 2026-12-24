package jenkins.plugins.jclouds.compute;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import java.util.Collection;
import java.util.Set;
import jenkins.model.Jenkins;
import jenkins.model.Tab;
import jenkins.model.TransientActionFactory;

/**
 * The tab of a cloud's agent templates.
 */
public class TemplatesTab extends Tab {

    public TemplatesTab(JCloudsCloud cloud) {
        super(cloud);
    }

    @Override
    public String getDisplayName() {
        return Messages.TemplatesTab_DisplayName();
    }

    @Override
    public String getIconFileName() {
        return "symbol-details";
    }

    @Override
    public String getUrlName() {
        return "templates";
    }

    @Extension
    public static final class Factory extends TransientActionFactory<JCloudsCloud> {

        @Override
        public Class<JCloudsCloud> type() {
            return JCloudsCloud.class;
        }

        @NonNull
        @Override
        public Collection<? extends Tab> createFor(@NonNull JCloudsCloud cloud) {
            if (!Jenkins.get().hasPermission(Jenkins.SYSTEM_READ)) {
                return Set.of();
            }
            return Set.of(new TemplatesTab(cloud));
        }
    }
}
