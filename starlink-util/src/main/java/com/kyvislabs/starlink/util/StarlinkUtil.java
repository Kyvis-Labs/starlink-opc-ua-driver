package com.kyvislabs.starlink.util;

import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.DescriptorProtos.FileDescriptorSet;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.FileDescriptor;
import com.google.protobuf.DynamicMessage;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.MethodDescriptor;
import io.grpc.protobuf.ProtoUtils;
import io.grpc.reflection.v1alpha.ServerReflectionGrpc;
import io.grpc.reflection.v1alpha.ServerReflectionRequest;
import io.grpc.reflection.v1alpha.ServerReflectionResponse;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.StreamObserver;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class StarlinkUtil {

    private static final String DEFAULT_HOST = "192.168.100.1";
    private static final int DEFAULT_PORT = 9200;

    public static void main(String[] args) throws Exception {
        String host = DEFAULT_HOST;
        int port = DEFAULT_PORT;
        boolean dumpProto = false;
        boolean dumpDescriptors = false;
        String descriptorOutFile = "starlink-descriptors.bin";
        String api = "both";

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--host", "-h" -> host = args[++i];
                case "--port", "-p" -> port = Integer.parseInt(args[++i]);
                case "--api", "-a" -> api = args[++i].toLowerCase();
                case "--dump-proto" -> dumpProto = true;
                case "--dump-descriptors" -> dumpDescriptors = true;
                case "--descriptor-out", "-o" -> descriptorOutFile = args[++i];
                case "--help" -> {
                    printUsage();
                    return;
                }
            }
        }

        System.out.println("Starlink Utility (Reflection-based)");
        System.out.println("===================================");
        System.out.printf("Target: %s:%d%n%n", host, port);

        ManagedChannel channel = ManagedChannelBuilder
            .forAddress(host, port)
            .usePlaintext()
            .build();

        try {
            // Step 1: Use gRPC reflection to discover the actual proto schema
            System.out.println("Discovering proto schema via gRPC reflection...");
            Map<String, FileDescriptor> descriptors = resolveDescriptors(channel);

            FileDescriptor deviceFile = null;
            for (var entry : descriptors.entrySet()) {
                for (var svc : entry.getValue().getServices()) {
                    if (svc.getFullName().equals("SpaceX.API.Device.Device")) {
                        deviceFile = entry.getValue();
                    }
                }
            }

            if (deviceFile == null) {
                System.out.println("[FAIL] Could not find SpaceX.API.Device.Device service.");
                return;
            }

            System.out.printf("Found proto: %s%n%n", deviceFile.getName());

            if (dumpProto) {
                dumpProtoSchema(deviceFile, descriptors);
                return;
            }

            if (dumpDescriptors) {
                dumpBinaryDescriptors(descriptors, descriptorOutFile);
                return;
            }

            Descriptor requestDesc = findMessage(descriptors, "SpaceX.API.Device.Request");
            Descriptor responseDesc = findMessage(descriptors, "SpaceX.API.Device.Response");

            if (requestDesc == null || responseDesc == null) {
                System.out.println("[FAIL] Could not find Request/Response message types.");
                return;
            }

            // Step 2: Test APIs using dynamic messages with the real schema
            if ("enterprise".equals(api) || "both".equals(api)) {
                testEnterprise(channel, requestDesc, responseDesc, descriptors);
            }
            if ("consumer".equals(api) || "both".equals(api)) {
                testConsumer(channel, requestDesc, responseDesc, descriptors);
            }

        } finally {
            channel.shutdown().awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private static void testEnterprise(
        Channel channel,
        Descriptor requestDesc,
        Descriptor responseDesc,
        Map<String, FileDescriptor> descriptors
    ) {
        System.out.println("--- Enterprise API (get_diagnostics) ---");
        System.out.println();

        FieldDescriptor getDiagField = requestDesc.findFieldByName("get_diagnostics");
        if (getDiagField == null) {
            System.out.println("  [SKIP] Request has no 'get_diagnostics' field.");
            System.out.println();
            return;
        }

        try {
            Descriptor getDiagReqDesc = getDiagField.getMessageType();
            DynamicMessage innerReq = DynamicMessage.getDefaultInstance(getDiagReqDesc);
            DynamicMessage request = DynamicMessage.newBuilder(requestDesc)
                .setField(getDiagField, innerReq)
                .build();

            DynamicMessage response = callHandle(channel, requestDesc, responseDesc, request);
            printAllFields(response, "  ");
            System.out.println("  [OK] Enterprise API is supported.");
        } catch (Exception e) {
            System.out.printf("  [FAIL] %s%n", e.getMessage());
        }

        System.out.println();
    }

    private static void testConsumer(
        Channel channel,
        Descriptor requestDesc,
        Descriptor responseDesc,
        Map<String, FileDescriptor> descriptors
    ) {
        System.out.println("--- Consumer API (get_status) ---");
        System.out.println();

        FieldDescriptor getStatusField = requestDesc.findFieldByName("get_status");
        if (getStatusField == null) {
            System.out.println("  [SKIP] Request has no 'get_status' field.");
            System.out.println();
            return;
        }

        try {
            Descriptor getStatusReqDesc = getStatusField.getMessageType();
            DynamicMessage innerReq = DynamicMessage.getDefaultInstance(getStatusReqDesc);
            DynamicMessage request = DynamicMessage.newBuilder(requestDesc)
                .setField(getStatusField, innerReq)
                .build();

            DynamicMessage response = callHandle(channel, requestDesc, responseDesc, request);
            printAllFields(response, "  ");
            System.out.println("  [OK] Consumer API is supported.");
        } catch (Exception e) {
            System.out.printf("  [FAIL] %s%n", e.getMessage());
        }

        System.out.println();
    }

    private static DynamicMessage callHandle(
        Channel channel,
        Descriptor requestDesc,
        Descriptor responseDesc,
        DynamicMessage request
    ) {
        MethodDescriptor<DynamicMessage, DynamicMessage> methodDesc =
            MethodDescriptor.<DynamicMessage, DynamicMessage>newBuilder()
                .setType(MethodDescriptor.MethodType.UNARY)
                .setFullMethodName("SpaceX.API.Device.Device/Handle")
                .setRequestMarshaller(ProtoUtils.marshaller(
                    DynamicMessage.getDefaultInstance(requestDesc)))
                .setResponseMarshaller(ProtoUtils.marshaller(
                    DynamicMessage.getDefaultInstance(responseDesc)))
                .build();

        return ClientCalls.blockingUnaryCall(
            channel, methodDesc, CallOptions.DEFAULT.withDeadlineAfter(10, TimeUnit.SECONDS),
            request);
    }

    private static void printAllFields(DynamicMessage msg, String indent) {
        for (var entry : msg.getAllFields().entrySet()) {
            FieldDescriptor field = entry.getKey();
            Object value = entry.getValue();

            if (value instanceof DynamicMessage subMsg) {
                System.out.printf("%s%s:%n", indent, field.getName());
                printAllFields(subMsg, indent + "  ");
            } else if (value instanceof EnumValueDescriptor enumVal) {
                System.out.printf("%s%-40s %s%n", indent, field.getName() + ":", enumVal.getName());
            } else if (value instanceof List<?> list) {
                if (!list.isEmpty() && list.get(0) instanceof DynamicMessage) {
                    for (int i = 0; i < list.size(); i++) {
                        System.out.printf("%s%s[%d]:%n", indent, field.getName(), i);
                        printAllFields((DynamicMessage) list.get(i), indent + "  ");
                    }
                } else {
                    System.out.printf("%s%-40s %s%n", indent, field.getName() + ":", list);
                }
            } else if (value instanceof Float f) {
                System.out.printf("%s%-40s %.4f%n", indent, field.getName() + ":", f);
            } else if (value instanceof Double d) {
                System.out.printf("%s%-40s %.6f%n", indent, field.getName() + ":", d);
            } else {
                System.out.printf("%s%-40s %s%n", indent, field.getName() + ":", value);
            }
        }
    }

    // ==================== gRPC Reflection ====================

    private static Map<String, FileDescriptor> resolveDescriptors(ManagedChannel channel)
        throws Exception {

        var reflectionStub = ServerReflectionGrpc.newStub(channel);
        Map<String, FileDescriptorProto> protoMap = new HashMap<>();

        // First, list all services
        List<String> serviceNames = listServices(reflectionStub);
        System.out.printf("Services found: %s%n", serviceNames);

        // Then resolve each service's file descriptor
        for (String service : serviceNames) {
            if (service.contains("reflection")) continue;
            resolveService(reflectionStub, service, protoMap);
        }

        // Build FileDescriptor objects with proper dependency ordering
        Map<String, FileDescriptor> resolved = new HashMap<>();
        for (var entry : protoMap.entrySet()) {
            buildFileDescriptor(entry.getValue(), protoMap, resolved);
        }

        return resolved;
    }

    private static List<String> listServices(ServerReflectionGrpc.ServerReflectionStub stub)
        throws Exception {

        List<String> services = new ArrayList<>();
        CountDownLatch latch = new CountDownLatch(1);
        List<Throwable> errors = new ArrayList<>();

        StreamObserver<ServerReflectionRequest> reqStream = stub.serverReflectionInfo(
            new StreamObserver<>() {
                @Override
                public void onNext(ServerReflectionResponse resp) {
                    if (resp.hasListServicesResponse()) {
                        for (var svc : resp.getListServicesResponse().getServiceList()) {
                            services.add(svc.getName());
                        }
                    }
                }

                @Override
                public void onError(Throwable t) {
                    errors.add(t);
                    latch.countDown();
                }

                @Override
                public void onCompleted() {
                    latch.countDown();
                }
            });

        reqStream.onNext(ServerReflectionRequest.newBuilder()
            .setListServices("")
            .build());
        reqStream.onCompleted();

        if (!latch.await(10, TimeUnit.SECONDS)) {
            throw new RuntimeException("Timeout listing services");
        }
        if (!errors.isEmpty()) {
            throw new RuntimeException("Error listing services", errors.get(0));
        }

        return services;
    }

    private static void resolveService(
        ServerReflectionGrpc.ServerReflectionStub stub,
        String serviceName,
        Map<String, FileDescriptorProto> protoMap
    ) throws Exception {

        CountDownLatch latch = new CountDownLatch(1);
        List<Throwable> errors = new ArrayList<>();

        StreamObserver<ServerReflectionRequest> reqStream = stub.serverReflectionInfo(
            new StreamObserver<>() {
                @Override
                public void onNext(ServerReflectionResponse resp) {
                    if (resp.hasFileDescriptorResponse()) {
                        for (var bytes : resp.getFileDescriptorResponse()
                            .getFileDescriptorProtoList()) {
                            try {
                                FileDescriptorProto fdp = FileDescriptorProto.parseFrom(bytes);
                                protoMap.put(fdp.getName(), fdp);
                            } catch (Exception e) {
                                errors.add(e);
                            }
                        }
                    }
                }

                @Override
                public void onError(Throwable t) {
                    errors.add(t);
                    latch.countDown();
                }

                @Override
                public void onCompleted() {
                    latch.countDown();
                }
            });

        reqStream.onNext(ServerReflectionRequest.newBuilder()
            .setFileContainingSymbol(serviceName)
            .build());
        reqStream.onCompleted();

        if (!latch.await(10, TimeUnit.SECONDS)) {
            throw new RuntimeException("Timeout resolving " + serviceName);
        }
        if (!errors.isEmpty()) {
            throw new RuntimeException("Error resolving " + serviceName, errors.get(0));
        }
    }

    private static FileDescriptor buildFileDescriptor(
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

    private static Descriptor findMessage(Map<String, FileDescriptor> descriptors, String fullName) {
        for (var fd : descriptors.values()) {
            for (var msg : fd.getMessageTypes()) {
                if (msg.getFullName().equals(fullName)) return msg;
            }
        }
        return null;
    }

    // ==================== Proto Dump ====================

    private static void dumpProtoSchema(
        FileDescriptor deviceFile,
        Map<String, FileDescriptor> descriptors
    ) {
        System.out.println("=== Proto Schema Dump ===");
        System.out.println();

        for (var fd : descriptors.values()) {
            System.out.printf("// File: %s%n", fd.getName());
            System.out.printf("// Package: %s%n%n", fd.getPackage());

            for (var enumType : fd.getEnumTypes()) {
                System.out.printf("enum %s {%n", enumType.getName());
                for (var val : enumType.getValues()) {
                    System.out.printf("    %s = %d;%n", val.getName(), val.getNumber());
                }
                System.out.println("}");
                System.out.println();
            }

            for (var msg : fd.getMessageTypes()) {
                dumpMessage(msg, "");
            }

            for (var svc : fd.getServices()) {
                System.out.printf("service %s {%n", svc.getName());
                for (var method : svc.getMethods()) {
                    System.out.printf("    rpc %s(%s) returns (%s);%n",
                        method.getName(),
                        method.getInputType().getName(),
                        method.getOutputType().getName());
                }
                System.out.println("}");
                System.out.println();
            }
        }
    }

    private static void dumpMessage(Descriptor msg, String indent) {
        System.out.printf("%smessage %s {%n", indent, msg.getName());

        for (var enumType : msg.getEnumTypes()) {
            System.out.printf("%s    enum %s {%n", indent, enumType.getName());
            for (var val : enumType.getValues()) {
                System.out.printf("%s        %s = %d;%n", indent, val.getName(), val.getNumber());
            }
            System.out.printf("%s    }%n", indent);
        }

        for (var nested : msg.getNestedTypes()) {
            // Skip map entry types
            if (nested.getOptions().getMapEntry()) continue;
            dumpMessage(nested, indent + "    ");
        }

        var oneofs = msg.getOneofs();
        var oneofFields = new java.util.HashSet<FieldDescriptor>();
        for (var oneof : oneofs) {
            // Skip synthetic oneofs (proto3 optional)
            if (oneof.isSynthetic()) continue;
            System.out.printf("%s    oneof %s {%n", indent, oneof.getName());
            for (var field : oneof.getFields()) {
                oneofFields.add(field);
                printField(field, indent + "        ");
            }
            System.out.printf("%s    }%n", indent);
        }

        for (var field : msg.getFields()) {
            if (oneofFields.contains(field)) continue;
            printField(field, indent + "    ");
        }

        System.out.printf("%s}%n%n", indent);
    }

    private static void printField(FieldDescriptor field, String indent) {
        String type;
        if (field.getType() == FieldDescriptor.Type.MESSAGE) {
            type = field.getMessageType().getName();
        } else if (field.getType() == FieldDescriptor.Type.ENUM) {
            type = field.getEnumType().getName();
        } else {
            type = field.getType().name().toLowerCase();
        }

        String repeated = field.isRepeated() ? "repeated " : "";
        System.out.printf("%s%s%s %s = %d;%n", indent, repeated, type, field.getName(), field.getNumber());
    }

    private static void dumpBinaryDescriptors(
        Map<String, FileDescriptor> descriptors, String outFile
    ) throws Exception {
        FileDescriptorSet.Builder fdsBuilder = FileDescriptorSet.newBuilder();
        for (var fd : descriptors.values()) {
            fdsBuilder.addFile(fd.toProto());
        }
        FileDescriptorSet fds = fdsBuilder.build();

        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            fds.writeTo(fos);
        }

        System.out.printf("Wrote %d file descriptors (%d bytes) to %s%n",
            fds.getFileCount(), fds.getSerializedSize(), outFile);
    }

    private static void printUsage() {
        System.out.println("Usage: java -jar starlink-util.jar [options]");
        System.out.println();
        System.out.println("Options:");
        System.out.println("  --host, -h <host>    Dishy hostname/IP (default: 192.168.100.1)");
        System.out.println("  --port, -p <port>    Dishy gRPC port (default: 9200)");
        System.out.println("  --api, -a <type>     API to test: enterprise, consumer, or both (default: both)");
        System.out.println("  --dump-proto         Dump the actual proto schema from the dish and exit");
        System.out.println("  --dump-descriptors   Dump binary FileDescriptorSet to file and exit");
        System.out.println("  --descriptor-out, -o Output file for --dump-descriptors (default: starlink-descriptors.bin)");
        System.out.println("  --help               Show this help");
    }
}
