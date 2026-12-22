package dev.wander.android.opentagviewer.python;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.chaquo.python.Kwarg;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Which certificate authorities the app's Python trusts, asked of Chaquopy's real runtime.
 *
 * <p><b>The desktop tests cannot answer this.</b> On a phone, Chaquopy replaces
 * {@code ssl.SSLContext.set_default_verify_paths} with its own, which loads a CA list frozen at the
 * Chaquopy version, and 16.1.0's still trusts the roots behind the eMudhra key compromise
 * (GHSA-6q48-6c7w-9gw2 / CVE-2026-144304). {@code trust_store.py} replaces that in turn.
 * {@code test_trust_store.py} imitates the override on CPython; this checks it on the interpreter
 * the app ships. See AGENTS.md rule 25.
 */
@RunWith(AndroidJUnit4.class)
public class PythonTrustsTheRightCertificateAuthoritiesTest {

    private static Python py;

    @BeforeClass
    public static void startPython() {
        if (!Python.isStarted()) {
            Python.start(new AndroidPlatform(
                    getInstrumentation().getTargetContext().getApplicationContext()));
        }
        py = Python.getInstance();
        // What the app imports first, and therefore what installs the list. Importing
        // trust_store directly would pass even if main.py had stopped doing it.
        py.getModule("main");
    }

    private static Set<String> refused() {
        final PyObject distrusted = py.getModule("trust_store").get("DISTRUSTED_ROOTS");
        final Set<String> refused = new HashSet<>();
        for (final PyObject key : distrusted.asMap().keySet()) {
            refused.add(key.toString());
        }
        assertFalse("trust_store refuses no roots, so this test checks nothing", refused.isEmpty());
        return refused;
    }

    /** The SHA-256 of every root a context trusts. */
    private static Set<String> trustedBy(final PyObject context) {
        final PyObject trustStore = py.getModule("trust_store");
        final Set<String> fingerprints = new HashSet<>();
        for (final PyObject der
                : context.callAttr("get_ca_certs", new Kwarg("binary_form", true)).asList()) {
            fingerprints.add(trustStore.callAttr("fingerprint", der).toString());
        }
        return fingerprints;
    }

    @Test
    public void aNewContextTrustsNeitherEmudhraRoot() {
        final Set<String> trusted =
                trustedBy(py.getModule("ssl").callAttr("create_default_context"));

        assertTrue("a default context still trusts a refused root",
                Collections.disjoint(refused(), trusted));
    }

    /**
     * The list in use is certifi's, which is what says Chaquopy's own was replaced rather than
     * merely filtered - and that certifi's data file can be read from inside the APK at all.
     */
    @Test
    public void theListInUseIsCertifisLessTheRefusedRoots() {
        final PyObject trustStore = py.getModule("trust_store");
        final PyObject fromCertifi = trustStore.callAttr("without_distrusted",
                trustStore.callAttr("certificates_in",
                        py.getModule("certifi").callAttr("contents")));

        final Set<String> trusted =
                trustedBy(py.getModule("ssl").callAttr("create_default_context"));

        assertTrue("an empty list would fail every request instead", trusted.size() > 100);
        assertEquals(fromCertifi.asList().size(), trusted.size());
    }

    /**
     * FindMy.py's context, which every request to Apple is verified with, gets the new list and
     * still has the Apple root it adds itself.
     */
    @Test
    public void findMysAppleContextGetsTheList() {
        final PyObject tls = py.getModule("findmy.util.tls");
        final Set<String> trusted = trustedBy(tls.callAttr("apple_trust_context"));

        assertTrue("FindMy.py's context still trusts a refused root",
                Collections.disjoint(refused(), trusted));
        assertTrue("Apple's root, which gsa.apple.com chains to, is missing",
                trusted.contains(tls.get("APPLE_ROOT_CA_SHA256").callAttr("hex").toString()));
    }

    /**
     * aiohttp builds its default contexts when it is imported. One built before trust_store had
     * run would keep Chaquopy's list, which is why main.py imports trust_store first.
     */
    @Test
    public void aiohttpsImportTimeContextGetsTheList() {
        final PyObject verified = py.getModule("aiohttp.connector").get("_SSL_CONTEXT_VERIFIED");
        // Private to aiohttp. A failure rather than a skip if a later version renames it, because
        // this is the only check on a device that main.py imports trust_store early enough.
        assertNotNull("aiohttp no longer has _SSL_CONTEXT_VERIFIED", verified);

        assertTrue("aiohttp's default context was built before trust_store ran",
                Collections.disjoint(refused(), trustedBy(verified)));
    }
}
