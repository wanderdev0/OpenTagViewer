package dev.wander.android.opentagviewer.anisette;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import dev.wander.android.opentagviewer.anisette.AdiProvisioning.ProvisioningException;

/**
 * Apple's library says itself whether this phone's machine is still good. When it is not, a sign-in
 * registers a new one, and a widget's refresh does not.
 */
public class NotRegisteringAMachineForTheWidgetTest {

    @Test
    public void aMachineThatIsThereIsUsedByBoth() throws Exception {
        assertFalse(AdiProvisioning.hasToProvision(0, true));
        assertFalse(AdiProvisioning.hasToProvision(0, false));
    }

    @Test
    public void aLostOneIsReplacedOnlyWhereThatIsAllowed() throws Exception {
        assertTrue(AdiProvisioning.hasToProvision(AdiError.NOT_PROVISIONED, true));
        assertThrows(ProvisioningException.class,
                () -> AdiProvisioning.hasToProvision(AdiError.NOT_PROVISIONED, false));
    }

    @Test
    public void anyOtherTroubleIsTroubleForBoth() {
        assertThrows(ProvisioningException.class, () -> AdiProvisioning.hasToProvision(-45017, true));
        assertThrows(ProvisioningException.class, () -> AdiProvisioning.hasToProvision(-45017, false));
    }
}
