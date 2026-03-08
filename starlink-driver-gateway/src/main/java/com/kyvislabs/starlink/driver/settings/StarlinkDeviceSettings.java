package com.kyvislabs.starlink.driver.settings;

import com.inductiveautomation.ignition.gateway.localdb.persistence.LongField;
import com.inductiveautomation.ignition.gateway.localdb.persistence.PersistentRecord;
import com.inductiveautomation.ignition.gateway.localdb.persistence.RecordMeta;
import com.inductiveautomation.ignition.gateway.localdb.persistence.ReferenceField;
import com.inductiveautomation.ignition.gateway.localdb.persistence.StringField;
import com.inductiveautomation.ignition.gateway.localdb.persistence.IntField;
import com.inductiveautomation.ignition.gateway.opcua.server.api.DeviceSettingsRecord;
import java.io.Serial;
import simpleorm.dataset.SFieldFlags;

@Deprecated(since = "8.3.0")
@SuppressWarnings("unused")
public class StarlinkDeviceSettings extends PersistentRecord {

    @Serial
    private static final long serialVersionUID = 1L;

    public static final RecordMeta<StarlinkDeviceSettings> META =
        new RecordMeta<>(StarlinkDeviceSettings.class, "StarlinkDeviceSettings");

    public static final LongField DEVICE_SETTINGS_ID =
        new LongField(META, "DeviceSettingsId", SFieldFlags.SPRIMARY_KEY);

    public static final ReferenceField<DeviceSettingsRecord> DEVICE_SETTINGS = new ReferenceField<>(
        META,
        DeviceSettingsRecord.META,
        "DeviceSettings",
        DEVICE_SETTINGS_ID
    );

    public static final StringField HOSTNAME =
        new StringField(META, "Hostname", SFieldFlags.SMANDATORY);

    public static final IntField PORT =
        new IntField(META, "Port", SFieldFlags.SMANDATORY);

    public static final IntField POLL_RATE_SECONDS =
        new IntField(META, "PollRateSeconds", SFieldFlags.SMANDATORY);

    @Override
    public RecordMeta<?> getMeta() {
        return META;
    }
}
