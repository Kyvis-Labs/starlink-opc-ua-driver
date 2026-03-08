package com.kyvislabs.starlink.driver;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.DynamicMessage;
import com.inductiveautomation.ignition.gateway.opcua.server.api.Device;
import com.inductiveautomation.ignition.gateway.opcua.server.api.DeviceContext;
import io.grpc.CallOptions;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.MethodDescriptor;
import io.grpc.protobuf.ProtoUtils;
import io.grpc.stub.ClientCalls;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.eclipse.milo.opcua.sdk.core.AccessLevel;
import org.eclipse.milo.opcua.sdk.core.Reference;
import org.eclipse.milo.opcua.sdk.server.ManagedAddressSpaceWithLifecycle;
import org.eclipse.milo.opcua.sdk.server.items.DataItem;
import org.eclipse.milo.opcua.sdk.server.items.MonitoredItem;
import org.eclipse.milo.opcua.sdk.server.nodes.UaFolderNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilters;
import org.eclipse.milo.opcua.sdk.server.util.SubscriptionModel;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.OpcUaDataType;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class StarlinkDevice extends ManagedAddressSpaceWithLifecycle implements Device {

    private static final Set<AccessLevel> READ_ONLY = AccessLevel.READ_ONLY;
    private static final String[] REQUEST_FIELDS = {"get_status", "get_diagnostics"};

    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final SubscriptionModel subscriptionModel;
    private final DeviceContext context;
    private final StarlinkDeviceConfig config;

    private final Map<String, DataValue> tagValues = new ConcurrentHashMap<>();

    private ManagedChannel grpcChannel;
    private StarlinkSchemaResolver schema;
    private MethodDescriptor<DynamicMessage, DynamicMessage> handleMethod;

    // Multiple poll requests (get_status, get_diagnostics, etc.)
    private final Map<String, DynamicMessage> pollRequests = new LinkedHashMap<>();
    private final Set<String> nodesBuiltFor = ConcurrentHashMap.newKeySet();

    private volatile String deviceStatus = "Initializing";
    private UaFolderNode rootNode;

    public StarlinkDevice(DeviceContext context, StarlinkDeviceConfig config) {
        super(context.getServer());
        this.context = context;
        this.config = config;

        subscriptionModel = new SubscriptionModel(context.getServer(), this);

        getLifecycleManager().addLifecycle(subscriptionModel);
        getLifecycleManager().addStartupTask(this::onStartup);
        getLifecycleManager().addShutdownTask(this::onShutdown);
    }

    @Override
    public String getStatus() {
        return deviceStatus;
    }

    private void onStartup() {
        String host = config.connection().hostname();
        int port = config.connection().port();

        logger.info("Connecting to Starlink Dishy at {}:{}", host, port);

        grpcChannel = ManagedChannelBuilder
            .forAddress(host, port)
            .usePlaintext()
            .build();

        // Create root node
        rootNode = new UaFolderNode(
            getNodeContext(),
            context.nodeId(context.getName()),
            context.qualifiedName(String.format("[%s]", context.getName())),
            new LocalizedText(String.format("[%s]", context.getName()))
        );
        getNodeManager().addNode(rootNode);
        rootNode.addReference(new Reference(
            rootNode.getNodeId(),
            NodeIds.Organizes,
            context.getRootNodeId().expanded(),
            Reference.Direction.INVERSE
        ));

        try {
            deviceStatus = "Loading schema...";
            schema = new StarlinkSchemaResolver();
            schema.resolve(config.connection().descriptorFilePath());

            // Build the Handle method descriptor
            handleMethod = MethodDescriptor.<DynamicMessage, DynamicMessage>newBuilder()
                .setType(MethodDescriptor.MethodType.UNARY)
                .setFullMethodName("SpaceX.API.Device.Device/Handle")
                .setRequestMarshaller(ProtoUtils.marshaller(
                    DynamicMessage.getDefaultInstance(schema.getRequestDescriptor())))
                .setResponseMarshaller(ProtoUtils.marshaller(
                    DynamicMessage.getDefaultInstance(schema.getResponseDescriptor())))
                .build();

            // Build poll requests for all supported fields
            buildPollRequests();
            if (pollRequests.isEmpty()) {
                deviceStatus = "Error: no supported request fields found";
                logger.error("None of the expected request fields found in schema");
                return;
            }

            logger.info("Schema loaded, polling with: {}", pollRequests.keySet());

        } catch (Exception e) {
            deviceStatus = "Error loading schema: " + e.getMessage();
            logger.error("Failed to load Starlink proto schema", e);
            return;
        }

        // Start polling
        int pollRate = config.connection().pollRateSeconds();
        context.getGatewayContext().getExecutionManager().registerAtFixedRate(
            StarlinkDeviceExtensionPoint.TYPE_ID,
            context.getName(),
            this::pollDishy,
            pollRate,
            TimeUnit.SECONDS
        );

        onDataItemsCreated(
            context.getSubscriptionModel()
                .getDataItems(context.getName())
        );
    }

    private void buildPollRequests() {
        for (String fieldName : REQUEST_FIELDS) {
            FieldDescriptor reqField = schema.findRequestField(fieldName);
            if (reqField != null) {
                DynamicMessage innerReq = DynamicMessage.getDefaultInstance(reqField.getMessageType());
                DynamicMessage request = DynamicMessage.newBuilder(schema.getRequestDescriptor())
                    .setField(reqField, innerReq)
                    .build();
                pollRequests.put(fieldName, request);
                logger.info("Registered poll request: {}", fieldName);
            }
        }
    }

    private void onShutdown() {
        context.getSubscriptionModel()
            .getDataItems(context.getName())
            .forEach(item ->
                item.setQuality(new StatusCode(StatusCodes.Uncertain_LastUsableValue)));

        context.getGatewayContext()
            .getExecutionManager()
            .unRegister(StarlinkDeviceExtensionPoint.TYPE_ID, context.getName());

        if (grpcChannel != null) {
            try {
                grpcChannel.shutdown().awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                grpcChannel.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    // ==================== Polling ====================

    private void pollDishy() {
        if (handleMethod == null || pollRequests.isEmpty()) return;

        for (var entry : pollRequests.entrySet()) {
            String requestName = entry.getKey();
            DynamicMessage request = entry.getValue();

            ListenableFuture<DynamicMessage> future = ClientCalls.futureUnaryCall(
                grpcChannel.newCall(handleMethod,
                    CallOptions.DEFAULT.withDeadlineAfter(10, TimeUnit.SECONDS)),
                request);

            Futures.addCallback(future, new FutureCallback<>() {
                @Override
                public void onSuccess(DynamicMessage response) {
                    try {
                        processResponse(requestName, response);
                    } catch (Exception e) {
                        deviceStatus = "Error: " + e.getMessage();
                        logger.error("Error processing '{}' response", requestName, e);
                    }
                }

                @Override
                public void onFailure(Throwable t) {
                    deviceStatus = "Error: " + t.getMessage();
                    logger.warn("Failed to poll '{}': {}", requestName, t.getMessage());
                    setAllTagsToError();
                }
            }, MoreExecutors.directExecutor());
        }
    }

    private void processResponse(String requestName, DynamicMessage response) {
        // Find the populated response field (the oneof)
        DynamicMessage payload = null;
        String responseFieldName = null;
        for (var entry : response.getAllFields().entrySet()) {
            if (entry.getValue() instanceof DynamicMessage msg) {
                if (!msg.getAllFields().isEmpty()) {
                    payload = msg;
                    responseFieldName = entry.getKey().getName();
                }
            }
        }

        if (payload == null) {
            return;
        }

        // Use the response field name as the folder prefix (e.g., "dish_get_status")
        String prefix = responseFieldName;

        // Build nodes for this response type on first receipt
        if (nodesBuiltFor.add(responseFieldName)) {
            logger.info("Building node tree for '{}' response", responseFieldName);
            var folder = addFolder(rootNode, camelCase(responseFieldName), prefix);
            buildNodesFromDescriptor(folder, payload.getDescriptorForType(), prefix);

            onDataItemsCreated(
                context.getSubscriptionModel()
                    .getDataItems(context.getName())
            );
        }

        // Update tag values
        updateTagsFromMessage(payload, prefix);
        deviceStatus = "Connected";
    }

    // ==================== Dynamic node tree building ====================

    private void buildNodesFromDescriptor(UaFolderNode parent, Descriptor descriptor, String pathPrefix) {
        for (FieldDescriptor field : descriptor.getFields()) {
            String fieldName = field.getName();
            String tagPath = pathPrefix + "/" + fieldName;

            if (field.isRepeated()) {
                continue;
            }

            if (field.getType() == FieldDescriptor.Type.MESSAGE) {
                var folder = addFolder(parent, camelCase(fieldName), tagPath);
                buildNodesFromDescriptor(folder, field.getMessageType(), tagPath);
            } else {
                OpcUaDataType opcType = mapProtoType(field);
                addVariableNode(parent, tagPath, camelCase(fieldName), opcType);
            }
        }
    }

    private void updateTagsFromMessage(DynamicMessage msg, String pathPrefix) {
        Descriptor descriptor = msg.getDescriptorForType();
        for (FieldDescriptor field : descriptor.getFields()) {
            if (field.isRepeated()) {
                continue;
            }

            String tagPath = pathPrefix + "/" + field.getName();
            Object value = msg.getField(field);

            if (field.getType() == FieldDescriptor.Type.MESSAGE) {
                if (value instanceof DynamicMessage subMsg) {
                    updateTagsFromMessage(subMsg, tagPath);
                }
            } else if (value instanceof EnumValueDescriptor enumVal) {
                setTagValue(tagPath, new Variant(enumVal.getName()));
            } else if (value instanceof Integer i) {
                setTagValue(tagPath, new Variant(i));
            } else if (value instanceof Long l) {
                setTagValue(tagPath, new Variant(l));
            } else if (value instanceof Float f) {
                setTagValue(tagPath, new Variant(f));
            } else if (value instanceof Double d) {
                setTagValue(tagPath, new Variant(d));
            } else if (value instanceof Boolean b) {
                setTagValue(tagPath, new Variant(b));
            } else if (value instanceof String s) {
                setTagValue(tagPath, new Variant(s));
            } else {
                setTagValue(tagPath, new Variant(String.valueOf(value)));
            }
        }
    }

    // ==================== Helpers ====================

    private static OpcUaDataType mapProtoType(FieldDescriptor field) {
        return switch (field.getType()) {
            case BOOL -> OpcUaDataType.Boolean;
            case FLOAT -> OpcUaDataType.Float;
            case DOUBLE -> OpcUaDataType.Double;
            case INT32, SINT32, SFIXED32 -> OpcUaDataType.Int32;
            case INT64, SINT64, SFIXED64 -> OpcUaDataType.Int64;
            case UINT32, FIXED32 -> OpcUaDataType.UInt32;
            case UINT64, FIXED64 -> OpcUaDataType.UInt64;
            case STRING, ENUM -> OpcUaDataType.String;
            case BYTES -> OpcUaDataType.ByteString;
            default -> OpcUaDataType.String;
        };
    }

    private static String camelCase(String snakeCase) {
        StringBuilder sb = new StringBuilder();
        boolean nextUpper = true;
        for (char c : snakeCase.toCharArray()) {
            if (c == '_') {
                nextUpper = true;
            } else if (nextUpper) {
                sb.append(Character.toUpperCase(c));
                nextUpper = false;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private void setTagValue(String key, Variant value) {
        tagValues.put(key, new DataValue(value, StatusCode.GOOD));
    }

    private void setAllTagsToError() {
        for (String key : tagValues.keySet()) {
            tagValues.put(key, new DataValue(Variant.NULL_VALUE, new StatusCode(StatusCodes.Bad_CommunicationError)));
        }
    }

    private UaFolderNode addFolder(UaFolderNode parent, String displayName, String path) {
        var folder = new UaFolderNode(
            getNodeContext(),
            context.nodeId(path),
            context.qualifiedName(displayName),
            new LocalizedText(displayName)
        );
        getNodeManager().addNode(folder);
        parent.addOrganizes(folder);
        return folder;
    }

    private void addVariableNode(
        UaFolderNode parent,
        String tagKey,
        String displayName,
        OpcUaDataType dataType
    ) {
        tagValues.put(tagKey, new DataValue(Variant.NULL_VALUE, new StatusCode(StatusCodes.Uncertain_InitialValue)));

        UaVariableNode node = UaVariableNode.build(getNodeContext(), b ->
            b.setNodeId(context.nodeId(tagKey))
                .setBrowseName(context.qualifiedName(displayName))
                .setDisplayName(new LocalizedText(displayName))
                .setDataType(dataType.getNodeId())
                .setTypeDefinition(NodeIds.BaseDataVariableType)
                .setAccessLevel(READ_ONLY)
                .setUserAccessLevel(READ_ONLY)
                .build()
        );

        node.getFilterChain().addLast(
            AttributeFilters.getValue(ctx -> tagValues.getOrDefault(tagKey,
                new DataValue(Variant.NULL_VALUE, StatusCode.BAD)))
        );

        getNodeManager().addNode(node);
        parent.addOrganizes(node);
    }

    @Override
    public void onDataItemsCreated(List<DataItem> dataItems) {
        subscriptionModel.onDataItemsCreated(dataItems);
    }

    @Override
    public void onDataItemsModified(List<DataItem> dataItems) {
        subscriptionModel.onDataItemsModified(dataItems);
    }

    @Override
    public void onDataItemsDeleted(List<DataItem> dataItems) {
        subscriptionModel.onDataItemsDeleted(dataItems);
    }

    @Override
    public void onMonitoringModeChanged(List<MonitoredItem> monitoredItems) {
        subscriptionModel.onMonitoringModeChanged(monitoredItems);
    }
}
