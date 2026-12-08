package iped.rcp.app.startup;

import java.io.File;
import java.io.IOException;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;
import java.security.SignatureException;
import java.security.cert.CertificateException;
import java.util.Date;
import java.util.Hashtable;
import java.util.Locale;

import org.eclipse.osgi.signedcontent.SignedContent;
import org.eclipse.osgi.signedcontent.SignedContentEntry;
import org.eclipse.osgi.signedcontent.SignedContentFactory;
import org.eclipse.osgi.signedcontent.SignerInfo;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.InvalidSyntaxException;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;

/**
 * Signed content factory that answers "not signed" at once for a bundle
 * installed from a folder whose {@code META-INF} holds no signature file, and
 * hands every other request to the factory of the framework (task T204,
 * inventory CI-08).
 *
 * <p>
 * Since T204 the engine wrapper {@code iped.rcp.libs} and the Sleuthkit host
 * {@code iped.rcp.sleuthkit} are folders in the product
 * ({@code Eclipse-BundleShape: dir}), so that Equinox reads the jars nested in
 * them in place. Equinox 3.20 works out whether a bundle is signed the first
 * time it is asked, and keeps the answer for the life of the process; for a
 * folder bundle it streams every file of the folder through a jar stream one
 * byte at a time ({@code BundleToJarInputStream}), about 12 s for the ~420 MB
 * of jars of the wrapper (1.9 s for the same bundle as a jar). The engine
 * installs a {@code SecurityManager} when it loads the configuration of a case
 * ({@code Configuration.loadConfigurables}); from then on the first
 * {@code getBundleContext()} of the wrapper (log4j asks for it each time a
 * bundle logs for the first time) checks an {@code AdminPermission} whose
 * evaluation reads the signer property of the wrapper, so every UI that opened
 * a case waited those seconds before its window appeared.
 *
 * <p>
 * A folder bundle without {@code META-INF/*.SF} (nor a signature block file)
 * cannot be signed, so the answer is the one Equinox would work out; jar
 * bundles, signed folders and files go to the framework. The factory is
 * registered with the highest ranking, which the framework tracker of the
 * {@link SignedContentFactory} service follows, by the activator of this
 * bundle ({@link EarlyStartup}), before the application starts and so before
 * any case is opened.
 */
public final class UnsignedFolderBundles implements SignedContentFactory {

    /** The signed content of a bundle that is not signed. */
    static final SignedContent UNSIGNED = new SignedContent() {

        @Override
        public SignedContentEntry[] getSignedEntries() {
            return new SignedContentEntry[0];
        }

        @Override
        public SignedContentEntry getSignedEntry(String name) {
            return null;
        }

        @Override
        public SignerInfo[] getSignerInfos() {
            return new SignerInfo[0];
        }

        @Override
        public boolean isSigned() {
            return false;
        }

        @Override
        public Date getSigningTime(SignerInfo signerInfo) {
            return null;
        }

        @Override
        public SignerInfo getTSASignerInfo(SignerInfo signerInfo) {
            return null;
        }

        @Override
        public void checkValidity(SignerInfo signerInfo) {
            // nothing to check: no signer
        }
    };

    private final SignedContentFactory framework;

    /**
     * @param framework the factory of the framework, for every bundle this one
     *                  does not answer
     */
    public UnsignedFolderBundles(SignedContentFactory framework) {
        this.framework = framework;
    }

    /**
     * Registers a factory of this kind in front of the one of the framework
     * (the {@link SignedContentFactory} service of the system bundle). Never
     * throws: without the factory of the framework, or when the registration
     * fails, nothing is registered and Equinox works as before.
     *
     * @return the registration, or null when nothing was registered
     */
    public static ServiceRegistration<SignedContentFactory> register(BundleContext context) {
        try {
            SignedContentFactory framework = frameworkFactory(context);
            if (framework == null) {
                return null;
            }
            Hashtable<String, Object> properties = new Hashtable<>();
            properties.put(Constants.SERVICE_RANKING, Integer.MAX_VALUE);
            return context.registerService(SignedContentFactory.class, new UnsignedFolderBundles(framework),
                    properties);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The factory the system bundle registers, or null. */
    private static SignedContentFactory frameworkFactory(BundleContext context) {
        try {
            for (ServiceReference<SignedContentFactory> reference : context
                    .getServiceReferences(SignedContentFactory.class, null)) {
                Bundle owner = reference.getBundle();
                if (owner != null && owner.getBundleId() == Constants.SYSTEM_BUNDLE_ID) {
                    return context.getService(reference);
                }
            }
        } catch (InvalidSyntaxException e) {
            // cannot happen: no filter
        }
        return null;
    }

    @Override
    public SignedContent getSignedContent(File content) throws IOException, InvalidKeyException, SignatureException,
            CertificateException, NoSuchAlgorithmException, NoSuchProviderException {
        return framework.getSignedContent(content);
    }

    @Override
    public SignedContent getSignedContent(Bundle bundle) throws IOException, InvalidKeyException, SignatureException,
            CertificateException, NoSuchAlgorithmException, NoSuchProviderException {
        if (isUnsignedFolder(bundle)) {
            return UNSIGNED;
        }
        return framework.getSignedContent(bundle);
    }

    /**
     * Whether {@code bundle} was installed from a folder whose {@code META-INF}
     * holds no signature file. False whenever that cannot be told (the framework
     * then decides).
     */
    static boolean isUnsignedFolder(Bundle bundle) {
        File root;
        try {
            root = bundle.adapt(File.class);
        } catch (RuntimeException e) {
            return false;
        }
        if (root == null || !root.isDirectory()) {
            return false;
        }
        String[] signatures = new File(root, "META-INF").list((folder, name) -> isSignatureFile(name));
        return signatures != null && signatures.length == 0;
    }

    /**
     * Whether {@code name} is the name of a signature file or of a signature
     * block file of {@code META-INF}, as the jar verification of the JDK and
     * Equinox take them.
     */
    static boolean isSignatureFile(String name) {
        String upper = name.toUpperCase(Locale.ROOT);
        return upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA") || upper.endsWith(".EC");
    }
}
