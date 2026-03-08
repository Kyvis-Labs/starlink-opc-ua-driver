package com.kyvislabs.starlink.driver;

import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.DescriptorProtos.FileDescriptorSet;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.FileDescriptor;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves the Starlink proto schema from a bundled FileDescriptorSet
 * binary resource, avoiding runtime gRPC reflection entirely.
 *
 * The descriptor file can be regenerated from a live dish using:
 *   java -jar starlink-util.jar --dump-descriptors -o starlink-descriptors.bin
 */
public class StarlinkSchemaResolver {

    private static final Logger logger = LoggerFactory.getLogger(StarlinkSchemaResolver.class);
    private static final String DESCRIPTOR_RESOURCE = "/starlink-descriptors.bin";

    private final Map<String, FileDescriptor> fileDescriptors = new HashMap<>();
    private Descriptor requestDescriptor;
    private Descriptor responseDescriptor;

    public void resolve(String customFilePath) throws Exception {
        FileDescriptorSet fds;

        if (customFilePath != null && !customFilePath.isBlank()) {
            Path path = Path.of(customFilePath);
            if (!Files.exists(path)) {
                throw new IllegalStateException(
                    "Custom descriptor file not found: " + customFilePath);
            }
            logger.info("Loading Starlink proto schema from custom file: {}", customFilePath);
            try (InputStream is = new FileInputStream(path.toFile())) {
                fds = FileDescriptorSet.parseFrom(is);
            }
        } else {
            logger.info("Loading Starlink proto schema from bundled descriptors");
            InputStream is = getClass().getResourceAsStream(DESCRIPTOR_RESOURCE);
            if (is == null) {
                throw new IllegalStateException(
                    "Bundled descriptor resource not found: " + DESCRIPTOR_RESOURCE);
            }
            try (is) {
                fds = FileDescriptorSet.parseFrom(is);
            }
        }

        logger.info("Loaded {} file descriptors", fds.getFileCount());

        // Index by name
        Map<String, FileDescriptorProto> protoMap = new HashMap<>();
        for (FileDescriptorProto fdp : fds.getFileList()) {
            protoMap.put(fdp.getName(), fdp);
        }

        // Build FileDescriptor objects with proper dependency ordering
        Map<String, FileDescriptor> resolved = new HashMap<>();
        for (var entry : protoMap.entrySet()) {
            buildFileDescriptor(entry.getValue(), protoMap, resolved);
        }
        fileDescriptors.putAll(resolved);

        requestDescriptor = findMessage("SpaceX.API.Device.Request");
        responseDescriptor = findMessage("SpaceX.API.Device.Response");

        if (requestDescriptor == null || responseDescriptor == null) {
            throw new IllegalStateException(
                "Could not find SpaceX.API.Device.Request/Response in bundled schema");
        }

        logger.info("Schema resolved. Request has {} fields, Response has {} fields",
            requestDescriptor.getFields().size(), responseDescriptor.getFields().size());
    }

    public Descriptor getRequestDescriptor() {
        return requestDescriptor;
    }

    public Descriptor getResponseDescriptor() {
        return responseDescriptor;
    }

    public FieldDescriptor findRequestField(String name) {
        return requestDescriptor.findFieldByName(name);
    }

    public Descriptor findMessage(String fullName) {
        for (var fd : fileDescriptors.values()) {
            Descriptor found = searchMessages(fd.getMessageTypes(), fullName);
            if (found != null) return found;
        }
        return null;
    }

    private Descriptor searchMessages(List<Descriptor> messages, String fullName) {
        for (var msg : messages) {
            if (msg.getFullName().equals(fullName)) return msg;
            Descriptor nested = searchMessages(msg.getNestedTypes(), fullName);
            if (nested != null) return nested;
        }
        return null;
    }

    private FileDescriptor buildFileDescriptor(
        FileDescriptorProto proto,
        Map<String, FileDescriptorProto> protoMap,
        Map<String, FileDescriptor> resolved
    ) throws Exception {

        if (resolved.containsKey(proto.getName())) {
            return resolved.get(proto.getName());
        }

        List<FileDescriptor> deps = new ArrayList<>();
        for (String depName : proto.getDependencyList()) {
            FileDescriptorProto depProto = protoMap.get(depName);
            if (depProto != null) {
                deps.add(buildFileDescriptor(depProto, protoMap, resolved));
            }
        }

        FileDescriptor fd = FileDescriptor.buildFrom(proto, deps.toArray(new FileDescriptor[0]));
        resolved.put(proto.getName(), fd);
        return fd;
    }
}
