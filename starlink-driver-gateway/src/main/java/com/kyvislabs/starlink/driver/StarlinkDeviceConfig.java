package com.kyvislabs.starlink.driver;

import com.inductiveautomation.ignition.gateway.dataroutes.openapi.annotations.DefaultValue;
import com.inductiveautomation.ignition.gateway.dataroutes.openapi.annotations.Description;
import com.inductiveautomation.ignition.gateway.dataroutes.openapi.annotations.FormCategory;
import com.inductiveautomation.ignition.gateway.dataroutes.openapi.annotations.FormField;
import com.inductiveautomation.ignition.gateway.dataroutes.openapi.annotations.Label;
import com.inductiveautomation.ignition.gateway.dataroutes.openapi.annotations.Required;
import com.inductiveautomation.ignition.gateway.web.nav.FormFieldType;

public record StarlinkDeviceConfig(Connection connection) {

    record Connection(
        @FormCategory("CONNECTION")
        @Label("Dishy Hostname/IP*")
        @FormField(FormFieldType.TEXT)
        @DefaultValue("192.168.100.1")
        @Required
        @Description("Hostname or IP address of the Starlink Dishy.")
        String hostname,

        @FormCategory("CONNECTION")
        @Label("Dishy gRPC Port*")
        @FormField(FormFieldType.NUMBER)
        @DefaultValue("9200")
        @Required
        @Description("gRPC port of the Starlink Dishy.")
        int port,

        @FormCategory("CONNECTION")
        @Label("Poll Rate (seconds)*")
        @FormField(FormFieldType.NUMBER)
        @DefaultValue("5")
        @Required
        @Description("How often to poll the Dishy for updated data, in seconds.")
        int pollRateSeconds,

        @FormCategory("SCHEMA")
        @Label("Custom Descriptor File Path")
        @FormField(FormFieldType.TEXT)
        @DefaultValue("")
        @Description("Optional. Absolute path to a custom starlink-descriptors.bin file on the gateway server. "
            + "If empty, the bundled descriptor file is used. Generate with: "
            + "java -jar starlink-util.jar --dump-descriptors -o starlink-descriptors.bin")
        String descriptorFilePath
    ) {}
}
