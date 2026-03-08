# Starlink OPC UA Driver

An Ignition 8.3 module that connects to a Starlink Dishy terminal via gRPC and exposes real-time status and diagnostics data through Ignition's OPC UA server.

## Features

- Polls the Starlink Dishy for both **status** and **diagnostics** data
- Dynamically builds an OPC UA tag tree from the Dishy's protobuf schema
- Uses a bundled proto descriptor file — no runtime gRPC reflection needed
- Supports custom descriptor files for schema updates without recompiling
- Includes a standalone utility tool for testing connectivity and dumping schemas

## Project Structure

```
starlink-opc-ua-driver/
├── starlink-driver-gateway/   # Ignition gateway module (OPC UA device driver)
├── starlink-driver-build/     # Module packaging (.modl file)
└── starlink-util/             # Standalone utility tool (connectivity test, schema dump)
```

## Requirements

- **Ignition 8.3+**
- **Java 17+**
- **Maven 3.8+**
- Network access to the Starlink Dishy (default: `192.168.100.1:9200`)

## Building

```bash
# Build everything (module + utility tool)
mvn package

# Build only the Ignition module
mvn package -pl starlink-driver-build -am

# Build only the utility tool
mvn package -pl starlink-util -am
```

Build outputs:
- **Module**: `starlink-driver-build/target/Starlink-OPC-UA-Driver-unsigned.modl`
- **Utility**: `starlink-util/target/starlink-util-1.0.0-SNAPSHOT.jar`

> **Note**: The `.modl` file is unsigned. To install on a production Ignition gateway, you may need to enable unsigned modules in `ignition.conf` or sign the module with a valid certificate.

## Installation

1. Build the module (see above)
2. In Ignition Gateway, go to **Config > System > Modules**
3. Upload `Starlink-OPC-UA-Driver-unsigned.modl`
4. Go to **Config > OPC UA > Device Connections**
5. Create a new **StarlinkDevice** connection
6. Configure the Dishy hostname/IP and port

## Configuration

### Connection

| Setting | Default | Description |
|---------|---------|-------------|
| Dishy Hostname/IP | `192.168.100.1` | IP address or hostname of the Starlink Dishy |
| Dishy gRPC Port | `9200` | gRPC port on the Dishy |
| Poll Rate (seconds) | `5` | How often to poll for updated data |

### Schema

| Setting | Default | Description |
|---------|---------|-------------|
| Custom Descriptor File Path | *(empty)* | Optional path to a custom `starlink-descriptors.bin` file on the gateway server. If empty, the bundled descriptors are used. |

## OPC UA Tag Structure

Tags are organized under two folders based on the Dishy's gRPC response types:

### DishGetStatus
Real-time operational data including:
- **DeviceInfo** — ID, hardware/software version, boot count
- **DeviceState** — Uptime, UTC offset
- **Alerts** — Thermal throttle, motors stuck, obstruction, slow ethernet, heating, etc.
- **ObstructionStats** — Obstruction fraction, duration, validity
- **GpsStats** — GPS validity, satellite count
- **AlignmentStats** — Boresight azimuth/elevation, tilt angle, actuator state
- **ReadyStates** — Subsystem ready flags (SCP, L1L2, RF, AAP)
- **SoftwareUpdateStats** — Update state and progress
- Downlink/uplink throughput, pop ping latency, ethernet speed, mobility class, SNR status, and more

### DishGetDiagnostics
Diagnostic data including:
- **Alerts** — Diagnostic alert flags
- **Location** — GPS coordinates, altitude, uncertainty
- **AlignmentStats** — Boresight azimuth/elevation
- Hardware/software version, self-test results, disablement code

## Starlink Utility Tool

A standalone command-line tool for testing connectivity and managing the proto schema.

### Usage

```bash
java -jar starlink-util.jar [options]
```

### Options

| Option | Description |
|--------|-------------|
| `--host, -h <host>` | Dishy hostname/IP (default: `192.168.100.1`) |
| `--port, -p <port>` | Dishy gRPC port (default: `9200`) |
| `--api, -a <type>` | API to test: `enterprise`, `consumer`, or `both` (default: `both`) |
| `--dump-proto` | Dump the proto schema in human-readable format |
| `--dump-descriptors` | Dump binary `FileDescriptorSet` to a file |
| `--descriptor-out, -o <file>` | Output file for `--dump-descriptors` (default: `starlink-descriptors.bin`) |
| `--help` | Show help |

### Examples

```bash
# Test connectivity to the Dishy
java -jar starlink-util.jar

# Test with a custom host
java -jar starlink-util.jar --host 10.0.0.1

# Dump the proto schema
java -jar starlink-util.jar --dump-proto

# Generate a binary descriptor file
java -jar starlink-util.jar --dump-descriptors -o starlink-descriptors.bin
```

## Updating the Schema After a Firmware Update

If a Starlink firmware update changes the gRPC schema, you can update the module without recompiling:

1. Run the utility tool connected to the updated Dishy:
   ```bash
   java -jar starlink-util.jar --dump-descriptors -o starlink-descriptors.bin
   ```
2. Copy `starlink-descriptors.bin` to the Ignition gateway server
3. In the device configuration, set **Custom Descriptor File Path** to the file location (e.g., `/opt/ignition/data/starlink-descriptors.bin`)
4. Restart the device connection

## License

This project is licensed under the MIT License — see the [LICENSE](LICENSE) file for details.
