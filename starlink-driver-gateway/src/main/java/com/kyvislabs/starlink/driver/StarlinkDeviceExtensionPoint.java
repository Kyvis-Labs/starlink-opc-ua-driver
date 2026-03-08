package com.kyvislabs.starlink.driver;

import com.inductiveautomation.ignition.gateway.config.ValidationErrors.Builder;
import com.inductiveautomation.ignition.gateway.dataroutes.openapi.SchemaUtil;
import com.inductiveautomation.ignition.gateway.opcua.server.api.Device;
import com.inductiveautomation.ignition.gateway.opcua.server.api.DeviceContext;
import com.inductiveautomation.ignition.gateway.opcua.server.api.DeviceExtensionPoint;
import com.inductiveautomation.ignition.gateway.opcua.server.api.DeviceProfileConfig;
import com.inductiveautomation.ignition.gateway.web.nav.ExtensionPointResourceForm;
import com.inductiveautomation.ignition.gateway.web.nav.WebUiComponent;
import java.util.Optional;
import java.util.Set;

public class StarlinkDeviceExtensionPoint extends DeviceExtensionPoint<StarlinkDeviceConfig> {

    public static final String TYPE_ID = "kyvislabs.io.StarlinkDevice";

    public StarlinkDeviceExtensionPoint() {
        super(
            TYPE_ID,
            "StarlinkDevice.Meta.DisplayName",
            "StarlinkDevice.Meta.Description",
            StarlinkDeviceConfig.class
        );
    }

    @Override
    protected Device createDevice(
        DeviceContext context,
        DeviceProfileConfig profileConfig,
        StarlinkDeviceConfig deviceConfig
    ) {
        return new StarlinkDevice(context, deviceConfig);
    }

    @Override
    public Optional<WebUiComponent> getWebUiComponent(ComponentType type) {
        return Optional.of(
            new ExtensionPointResourceForm(
                DeviceExtensionPoint.DEVICE_RESOURCE_TYPE,
                "Device Connection",
                TYPE_ID,
                SchemaUtil.fromType(DeviceProfileConfig.class),
                SchemaUtil.fromType(StarlinkDeviceConfig.class),
                Set.of()
            )
        );
    }

    @Override
    protected void validate(StarlinkDeviceConfig config, Builder errors) {
        errors.check(
            config.connection() != null
                && config.connection().hostname() != null
                && !config.connection().hostname().isBlank(),
            "Hostname is required"
        );
        if (config.connection() != null) {
            errors.check(config.connection().port() > 0 && config.connection().port() <= 65535,
                "Port must be between 1 and 65535");
            errors.check(config.connection().pollRateSeconds() >= 1,
                "Poll rate must be at least 1 second");
        }
    }
}
