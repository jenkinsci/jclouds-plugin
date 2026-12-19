## Changelog

### Version 2.48 (Dec 19, 2026)
- Pause between attempts to connect a new agent, and stop waiting when interrupted ([#385](https://github.com/jenkinsci/jclouds-plugin/pull/385))
- Fix logging errors of supplemental nodes, and keep an interrupt while they launch ([#384](https://github.com/jenkinsci/jclouds-plugin/pull/384))
- Fix merging user data and listing templates with the CLI ([#383](https://github.com/jenkinsci/jclouds-plugin/pull/383))
- Fix copying templates, and save templates created with the CLI ([#382](https://github.com/jenkinsci/jclouds-plugin/pull/382))
- Fix exporting and importing templates with the CLI ([#381](https://github.com/jenkinsci/jclouds-plugin/pull/381))
- Fix the metadata publishing for unsupported providers ([#380](https://github.com/jenkinsci/jclouds-plugin/pull/380))
- Fix leaked supplemental instances and capacity check failures of the build wrapper ([#379](https://github.com/jenkinsci/jclouds-plugin/pull/379))
- Fix spurious "wait for phone home timed out" errors when launching agents ([#377](https://github.com/jenkinsci/jclouds-plugin/pull/377))
- Remove the config migration of versions before 2.14, fix loading clouds with JNLP templates without credentials ([#376](https://github.com/jenkinsci/jclouds-plugin/pull/376))
- Fix "Did you mean" warnings for existing image, hardware and location IDs ([#375](https://github.com/jenkinsci/jclouds-plugin/pull/375))
- Escape the addresses on the agent page and mark only the connection address ([#374](https://github.com/jenkinsci/jclouds-plugin/pull/374))
- Fix the selection of the address used to connect to agents ([#373](https://github.com/jenkinsci/jclouds-plugin/pull/373))
- Fix agents without delay sometimes being provisioned only by the periodic round ([#371](https://github.com/jenkinsci/jclouds-plugin/pull/371))
- Close uploaded files and limit waiting for the checksum in blobstore uploads ([#370](https://github.com/jenkinsci/jclouds-plugin/pull/370))
- Don't terminate busy agents marked for deletion, and say so in the UI ([#368](https://github.com/jenkinsci/jclouds-plugin/pull/368))
- Add the cloud option "Provision agents without delay" (based on the NoDelayProvisionerStrategy of the Kubernetes plugin, thanks to [@runzexia](https://github.com/runzexia)) ([#367](https://github.com/jenkinsci/jclouds-plugin/pull/367))
- Terminate idle agents of other templates when the instance cap is reached ([#366](https://github.com/jenkinsci/jclouds-plugin/pull/366))
- Count instances being created only once against the instance caps ([#365](https://github.com/jenkinsci/jclouds-plugin/pull/365))
- Add an instance cap per agent template ([#362](https://github.com/jenkinsci/jclouds-plugin/pull/362))
- Add "Remove prefix" and content type options to the blobstore publisher ([#361](https://github.com/jenkinsci/jclouds-plugin/pull/361))
- Close the SSH connection when a jclouds agent disconnects ([#360](https://github.com/jenkinsci/jclouds-plugin/pull/360))
- Do not let concurrent builds wait in the blobstore publisher ([#359](https://github.com/jenkinsci/jclouds-plugin/pull/359))
### Version 2.47 (Dec 16, 2026)
- Bump jclouds to 2.7.7 (fixing a XXE vulnerability)
- Handle replaced images without failing node creation
### Version 2.46 (Dec 11, 2026)
- Raised minimum requirements to Jenkins 2.568.3 and Java 21
- Use jenkins-button for the cloud template settings and delete buttons (#354 - Thanks to Jan Faracik)
- Track manually provisioned nodes in cloud-stats ([#356](https://github.com/jenkinsci/jclouds-plugin/pull/356))
### Version 2.45 (Apr 18, 2026)
- Fixed compatibility with jenkins > 2.541.3 ([#224](https://github.com/jenkinsci/jclouds-plugin/pull/224))
### Version 2.44 (Mar 05, 2026)
- Fixed a NPE when deleting a JClouds agent that was picked up after a jenkins restart
### Version 2.43 (Nov 29, 2025)
- Upgrade jclouds to 2.7.5
- Fixed a potential race in provisioning (thanks to Mike Bayer)
### Version 2.42 (Aug 2, 2025)
- After retirement of apache-jclouds, switch to own jclouds maintained by myself at https://github.com/felfert/jclouds
- Remove usages of Commons Lang 2
### Version 2.41 (May 28, 2025)
- Enable source formatting with spotless
- Major rework of GUI. Inspired by similar changes in the [kubernetes](https://github.com/jenkinsci/kubernetes-plugin/pull/1443) and [azure](https://github.com/jenkinsci/kubernetes-plugin/pull/1443) plugins, template configurations are now on separate pages. This simplifies editing of templates so that you know exactly which one you are editing. It also improves the performance of the cloud configuration page. In the templates overview, templates can also reordered with DnD.
### Version 2.40 (May 17, 2025)
- Major rework of CLI. Documentation [here](CLI.md)
- Added support for ecdsa-sha2-nistp256 and ssh-ed25519 key types when provisioning ssh-keys on agent nodes
### Version 2.39 (Apr 14, 2025)
- Fixed ([JENKINS-63731](https://github.com/jenkinsci/jclouds-plugin/issues/341))
- Enabled dependabot (thanks to Bruno Verachten)
- Added github CODEOWNERS (thanks to Bruno Verachten)
- Migrate from EE 8 to EE 9 in Jelly view (thanks to Basil Crow)
### Version 2.38 (released Feb 14, 2025)
- Fixed NumberFormatException in digitalocean2 provider
### Version 2.37 (released Feb 10, 2025)
- Migrated from EE 8 to EE 9 (thanks to Basil Crow)
- Disable static NAT on CloudStack, if assignPublicIp is disabled. Fixes (([JENKINS-74928](https://github.com/jenkinsci/jclouds-plugin/issues/351)
### Version 2.36 (released Feb 9, 2025)
- Updated jenkins base version and bom configuration
- Fixed build with java-21 by updating parent pom (Thanks to Mark Waite)
- Removed dependency on YUI. Fixes ([JENKINS-73539](https://github.com/jenkinsci/jenkins/issues/16498))
### Version 2.35 (released Mar 5, 2024)
- Updated jenkins base version and bom configuration (thanks to Aftab Alam)
- Fixup compatibility with jenkins >= 2.440.1
  - Support new agent.jar parameters when provisioning inbound (JNLP) agents
  - Updated GUI to match recent GUI updates in jenkins core
### Version 2.34 (released Jan 3, 2024)
- Added workaround for incompatibility of jclouds with newer GSON libs. Fixes ([JENKINS-72475](https://github.com/jenkinsci/jclouds-plugin/issues/347))
### Version 2.33 (released Nov 20, 2023)
- Removed dependency on Prototype.js
### Version 2.32 (released Nov 5, 2023)
- Migrated to jacarta-mail (thanks to Basil Crow)
- Refresh plugin for June 2023 (thanks to Basil Crow)
- Added post build action for taking agent offline, if build is unsuccessful.
### Version 2.31 (released Jan 30, 2023)
- Use `Cloud#getUrl` in /provision URL (thanks to Yaroslav Afenkin)
- Add optional indexName parameter to JCloudsBuildWrapper
### Version 2.30 (released Jan 26, 2023)
- Improve JCloudsBuildWrapper:
  - Add an optional parameter to specify an environment variable that receives the
    IP-address(es) of supplemental nodes.
  - Add an optional parameter to specify existing environment variables that get published
    to the supplemental nodes as properties (OpenStack and GCE only).
  - Add property `JCLOUDS_SUPPLEMENTAL_INDEX` to supplemental nodes in order to distinguish
    multiple supplemental nodes.
- Changes to upcoming styling of file upload in JCloudsUserWithKey (thanks to Tim Jacomb)
### Version 2.29 (released Jun 26, 2022)
- Optimize operation: No need for cleanup, if zero supplemental nodes were launched.
### Version 2.28 (released Jun 24, 2022)
- Improved usability:
  Print nice message instead of stacktrace if build was aborted while
  waiting for supplemental nodes to phone home.
### Version 2.27 (released Jun 24, 2022)
- Fixed several serialization problems with JCloudsBuildWrapper
- JCloudsBuildWrapper did not wait for supplemental nodes
- Supplemental nodes were not terminated, if build was aborted
- Use built-in Base64 encoder instead of JAXB (thanks to Basil Crow)
### Version 2.26 (released Apr 17, 2022)
- Removed shaded guava and guice in jclouds, because jenkins has updated guava/guice versions now (thanks to Basil Crow)
- Bump up jclouds version to 2.5.0. See [release notes](https://jclouds.apache.org/releasenotes/2.5.0/)
- Removed jclouds labs providers oneandone and profitbricks-rest, because they were removed in jclouds 2.5.0
### Version 2.25 (released Sep 22, 2021)
- Stop using deprecated `Util#join` (thanks to Basil Crow)
- Bump up jclouds version to 2.4.0. See [release notes](https://jclouds.apache.org/releasenotes/2.4.0/)
- Make jcloudsOneOffAgent available in pipeline snippet generator
- Make JCloudsBuildWrapper available as withJclouds in snippet generator
### Version 2.24 (released Aug 15, 2021)
- Prepare for core guava update. Fixes ([JENKINS-66318](https://github.com/jenkinsci/jclouds-plugin/issues/344))

### Version 2.23 (released Mar 22, 2021)
- Java11 compatibility
- Bump up jclouds to v2.3.0
- Moved jclouds-shaded into separate external project
- Added workaround for recent javax.mail versions
- Fixed misc. deprecation warnings

### Version 2.22 (released Mar 17, 2021)
- Replace table markup by div in jenkins >= 2.264 ([JENKINS-64537](https://github.com/jenkinsci/jclouds-plugin/issues/342))
- Bump up jclouds to v2.2.1

### Version 2.21 (released Mar 7, 2021)
- Fixed ([JENKINS-44613](https://github.com/jenkinsci/jclouds-plugin/issues/325))
- Enhanced error handling: Cloud nodes that fail to connect are now deleted. The old behavior can be restored by setting errorRetentionTime to -1

### Version 2.20 (released May 8, 2020)
- Fixed enabling/disabling of public IP assignment on GCE ([JENKINS-62199](https://github.com/jenkinsci/jclouds-plugin/issues/339))

### Version 2.19 (released May 8, 2020)
- broken. Do not use

### Version 2.18 (released April 25, 2020)
- Fixed a security issue: jclouds-expire cli command did not check permissions.
- Fixed race condition with OneOff slaves
- Fixed cleanup of OneOff slaves ([JENKINS-61788](https://github.com/jenkinsci/jclouds-plugin/issues/338))
- New feature: Provisioning of JNLP parameters (urls and credentials).

### Version 2.17 (released December 16, 2019)
- Fixed doc migration from wiki to github README.md

### Version 2.16 (released December 16, 2019)

-   Fixed subnet handling of aws-ec2 provider. Thanks to [Basil Peace](https://github.com/grv87). (Fixes [JENKINS-47301](https://github.com/jenkinsci/jclouds-plugin/issues/331))
-   Added support for GCP preemptible instances. Thanks to [Mathieu Tortuyaux](https://github.com/tormath1) (Fixes [JENKINS-44601](https://github.com/jenkinsci/jclouds-plugin/issues/324))
-   Added test case for cloud storage providers. Thanks to [Daniel Kutik](https://github.com/danielkutik)
-   Convert JCloudsOneOffSlave to a SimpleBuildWrapper so that it may be used from Pipeline scripts. Thanks to [Carlos Tadeu Panato Junior](https://github.com/cpanato)
-   Switch labels from entry to checkbox. Thanks to [Josh Soref](https://github.com/jsoref) (Fixes [JENKINS-55787](https://github.com/jenkinsci/github-plugin/issues/665))
-   Added jclouds-expire cli command
-   Added support for new SSHLauncher API in ssh-slaves plugin > v1.29.4.
-   Upgraded to [jclouds-2.2.0](https://jclouds.apache.org/releasenotes/2.2.0/) (Fixes [JENKINS-60499](https://github.com/jenkinsci/jclouds-plugin/issues/337))

### Version 2.15 (released August 6, 2019)

-   Fixed SECURITY-1482 / CVE-2019-10368 (CSRF) and CVE-2019-10369
    (permission check).
    \[[Advisory](https://jenkins.io/security/advisory/2019-08-07/)\]
-   Suppress binary userData in logs
    ([JENKINS-41989](https://github.com/jenkinsci/jclouds-plugin/issues/316))
-   Improve help for userData
-   Implement workaround for broken cloudbase-init mime handling
-   Added support for cloud statistics plugin (now a mandatory
    dependency)
-   Added packet provider (Thanks to Ignasi Barrera)
-   Added profitbricks provider (thanks to Ali Bazlamit)
-   Fixed GUI problem
    ([JENKINS-48986](https://github.com/jenkinsci/jenkins/issues/22516))
    (thanks to Tomasz Wojtun)
-   Upgrade to jclouds-2.1.0, (Fixes
    [JENKINS-42005](https://github.com/jenkinsci/jclouds-plugin/issues/317))
-   Added support for OpenStack keystone-V3 authentication

### Version 2.14 (released February 14, 2017)

-   Upgraded to config-file-provider-2.15.6
    ([JENKINS-41078](https://github.com/jenkinsci/config-file-provider-plugin/issues/524))

### Version 2.13 (released February 13, 2017)

-   Fixed class loading problem with bouncycastle resulting in
    InvalidKeySpecException: key spec not recognised.
    ([JENKINS-41186](https://github.com/jenkinsci/jclouds-plugin/issues/315))

### Version 2.12 (released December 16, 2016)

-   New template config option "Preferred Address" solves problem with
    multi-homed slaves.
    ([JENKINS-40342](https://github.com/jenkinsci/jclouds-plugin/issues/314))
-   Use gzip compression of userData on supporting cloud providers;
    (currently: aws-ec2, openstack-nova and openstack-nova-ec2)

### Version 2.11 (released December 5, 2016)

-   Upgrade to jclouds-2.0 (Among many improvents, this adds official
    support for GCE (Google) and DigitalOcean2)
-   Do not send null userData
    ([JENKINS-21108](https://github.com/jenkinsci/jclouds-plugin/issues/266))
-   Generate artificial suffix for Instances on EC2
    ([JENKINS-19935](https://github.com/jenkinsci/jclouds-plugin/issues/258))
-   Added missing license
    ([JENKINS-40028](https://github.com/jenkinsci/jclouds-plugin/issues/313))
-   Now shows IP address on node details page
    ([JENKINS-14398](https://github.com/jenkinsci/jclouds-plugin/issues/238))
-   Now uses the
    [config-file-provider-plugin](https://wiki.jenkins-ci.org/display/JENKINS/Config+File+Provider+Plugin)
    for initScripts and userData
-   Allows for multiple cloud-config snippets in userData
-   Merged OpenStack's assignFloatingIP setting into assignPublicIp
    (same semantic)
-   Improved automatic migration when upgrading the plugin. Now,
    upgrades from v2.8.1-1  
    should go seamlessly.

### Version 2.10 (released November 18, 2016)

-   Set Content-Length in blobstore requests
    ([JENKINS-23049](https://github.com/jenkinsci/jclouds-plugin/issues/278))
-   Generally improved blobstore error handling.
-   Blobstore publisher now can be further configured
    ([JENKINS-22178](https://github.com/jenkinsci/jclouds-plugin/issues/272))
-   Added missing dependency on ssh-credential plugin
-   Added config drive flag
    ([JENKINS-23454](https://github.com/jenkinsci/jclouds-plugin/issues/283))
-   Improved deletion of expired slave nodes
    ([JENKINS-27471](https://github.com/jenkinsci/jclouds-plugin/issues/296)
    and
    [JENKINS-28403](https://github.com/jenkinsci/jclouds-plugin/issues/297))
-   Supplmental instances now properly use phone home feature
-   Properly destroy stale instances after a forced reset/shutdown of
    jenkins

### Version 2.9 (released November 9, 2016)

-   All credential related settings now use the credential-plugin
-   New webhook for synchronizing slave availability (aka. phone-home
    for slaves)
-   Added CLI commands (jclouds-templates, jclouds-provision)
-   Fixed several potential XSS issues
-   Upgrade to jclouds-1.9.2
-   Safer cleanup of expired slaves
-   Added many missing help texts
-   Fixed classloader isolation problem with jenkins 2.29
    ([JENKINS-39505](https://github.com/jenkinsci/jclouds-plugin/issues/312))
-   Upgrade to ne credentials API
    ([JENKINS-35560](https://github.com/jenkinsci/jclouds-plugin/issues/311))
-   Fixed reconnection to running slaves after jenkins restart
    ([JENKINS-30556](https://github.com/jenkinsci/jclouds-plugin/issues/304))
-   Added workaround for image cache
    ([JENKINS-28815](https://github.com/jenkinsci/jclouds-plugin/issues/300))
-   Fixed NPE when setting retention time
    ([JENKINS-29136](https://github.com/jenkinsci/jclouds-plugin/issues/301))
-   Fixed floating ip bug on openstack
    ([JENKINS-26083](https://github.com/jenkinsci/jclouds-plugin/issues/294))
-   Fixed scheduling of matrix jobs and added ability to configure node
    usage mode
    ([JENKINS-25865](https://github.com/jenkinsci/jclouds-plugin/issues/292))
-   Fixed handling of OpenStack security groups
    ([JENKINS-22587](https://github.com/jenkinsci/jclouds-plugin/issues/275))
-   Added validation of various number fields

### Version 2.8.1-1 (released December 2, 2015)

-   Add flag for copying and executing `slave.jar` on Windows images

### Version 2.5.1 (released March 5, 2014)

-   Switch back to Java 1.6
-   Jclouds version updated to 1.7.1
-   Allow shading guava and jclouds
-   Added the DigitalOcean provider
-   Added an option to let users install private key in the slave
-   Added option to specify networks requirements for any provider

### Version 2.5 (released February 5, 2014)

-   Added OpenStack zones parameter to restrict spawning cloud slaves to
    them
-   Added capability to run slaves by specifying image name regexp
    instead of image ID
-   Bumped Java version to 1.7
-   Credential field is now password type
-   JCloudSlave now inherited from AbstractCloudSlave

### Version 2.4 (released August 27, 2013)

-   Bump up jclouds to 1.6.2-incubating.
-   Allow the user to not allocate a public IP address on CloudStack.
    ([JENKINS-18461](https://github.com/jenkinsci/jclouds-plugin/issues/254))
-   Various OpenStack fixes
-   Add support for user data and persisting credentials.
-   Various blobstore improvements
-   Don't print auth stack trace
    ([JENKINS-16632](https://github.com/jenkinsci/jclouds-plugin/issues/249))
-   Add forcible synchronized serial delay option
    ([JENKINS-15970](https://github.com/jenkinsci/jclouds-plugin/issues/246))

### Version 2.3 (released August 31, 2012)

-   Bump up jclouds to 1.5.0-beta.11.
-   Add the ability to override retention time for an individual
    template.
-   Now able to specify "Launch Instance" template as a string with
    parameter replacement enabled.

### Version 2.2.2 (released July 18, 2012)

-   Bump up jclouds to 1.5.0-beta.7.
-   Use Remote FS Root for Jenkins user home.
    ([JENKINS-14396](https://github.com/jenkinsci/jclouds-plugin/issues/236))

### Version 2.2.1 (released July 11, 2012)

-   Bump up jclouds to 1.5.0-beta.6.

### Version 2.2 (released June 22, 2012)

-   Based on JClouds 1.5.0-beta.4, adding support for a bunch of new
    cloud providers, including CloudStack 3.x, Greenqloud, and more.
-   Added Single Use Slave option - if enabled, the slave will only be
    used for one build and then deleted.
-   Dramatically improved performance of slave deletion, which should
    also help avoid lockups of Jenkins itself.

### Version 2.1.1 (released May 24, 2012)

-   Fixed a showstopper bug that actually broke everything UI-related.
    whoops!

### Version 2.1.0 (released May 23, 2012)

-   Bumped to JClouds 1.5.0-beta.1.
-   Initial support for spinning up non-slave instances as part of a
    build.
-   Don't create a Jenkins user on the slave if one already exists.
-   Add a configurable timeout for slave init.
-   Improved logging.

### Version 2.0.4 (released May 1, 2012)

-   Hardware ID wasn't being used.
-   Got rid of excess persisted NodeMetadata from slaves.
-   Cleaned up slave template UI.
-   Added option for infinite retention with retention time of -1.

### Version 2.0.3 (released Apr 26, 2012)

-   Modified package manifest to mask older guava jars from plugin's
    classloader, so that the plugin will work consistently on pre-1.463
    Jenkins releases.

### Version 2.0.2 (released Apr 25, 2012)

-   First real release.
-   Support for multiple clouds on a single Jenkins instance.
-   Auto-provisioning functional.
