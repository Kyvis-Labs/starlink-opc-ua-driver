package com.kyvislabs.starlink.driver;

import com.inductiveautomation.ignition.common.BundleUtil;
import com.inductiveautomation.ignition.common.licensing.LicenseState;
import com.inductiveautomation.ignition.gateway.model.GatewayContext;
import com.inductiveautomation.ignition.gateway.opcua.server.api.AbstractDeviceModuleHook;
import com.inductiveautomation.ignition.gateway.opcua.server.api.DeviceExtensionPoint;
import java.util.List;

public class ModuleHook extends AbstractDeviceModuleHook {

    @Override
    public void setup(GatewayContext context) {
        super.setup(context);
        BundleUtil.get().addBundle(StarlinkDevice.class);
    }

    @Override
    public void startup(LicenseState activationState) {
        super.startup(activationState);
    }

    @Override
    public void shutdown() {
        super.shutdown();
        BundleUtil.get().removeBundle(StarlinkDevice.class);
    }

    @Override
    protected List<DeviceExtensionPoint<?>> getDeviceExtensionPoints() {
        return List.of(new StarlinkDeviceExtensionPoint());
    }
}
