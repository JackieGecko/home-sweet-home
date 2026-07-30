package dev.iot.yandexservice.service;

import dev.iot.yandexservice.dto.*;
import dev.iot.yandexservice.exception.YandexApiException;
import dev.iot.yandexservice.mapper.YandexDiscoveredDeviceMapper;
import dev.iot.yandexservice.mapper.YandexDiscoveredRoomMapper;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import yandex.Yandex;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GrpcServerServiceTest {

    private static final String EXTERNAL_GROUP_ID = "chandelier-123";
    private static final String EXTERNAL_DEVICE_ID = "device-123";
    private static final String EXTERNAL_ROOM_ID = "room-123";
    private static final String ON_OFF_CAPABILITY = "devices.capabilities.on_off";

    @Mock
    private YandexRestClient yandexRestClient;

    @Mock
    private YandexDiscoveredDeviceMapper discoveredDeviceMapper;

    @Mock
    private YandexDiscoveredRoomMapper discoveredRoomMapper;

    @Mock
    private StreamObserver<Yandex.SetStateResponse> setStateResponseObserver;

    @Mock
    private StreamObserver<Yandex.GetStateResponse> getStateResponseObserver;

    @Mock
    private StreamObserver<Yandex.ListDevicesResponse> listDevicesResponseObserver;

    private GrpcServerService grpcServerService;

    @BeforeEach
    void setUp() {
        grpcServerService = new GrpcServerService(yandexRestClient, discoveredDeviceMapper, discoveredRoomMapper);
    }

    @Test
    @DisplayName("Should answer with the devices and rooms produced by the mappers")
    void shouldListDevicesSuccessfully() {
        Yandex.ListDevicesRequest request = Yandex.ListDevicesRequest.getDefaultInstance();

        UserInfoResponse userInfo = userInfoResponse("ok");
        when(yandexRestClient.getUserInfo()).thenReturn(userInfo);

        Yandex.DiscoveredDevice chandelier = Yandex.DiscoveredDevice.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setType(Yandex.DeviceType.LAMP)
                .setName("Люстра")
                .setRoomExternalId(EXTERNAL_ROOM_ID)
                .setKind(Yandex.TargetKind.GROUP)
                .build();
        Yandex.DiscoveredRoom room = Yandex.DiscoveredRoom.newBuilder()
                .setExternalId(EXTERNAL_ROOM_ID)
                .setName("Комната")
                .build();
        when(discoveredDeviceMapper.toDiscoveredDevices(userInfo)).thenReturn(List.of(chandelier));
        when(discoveredRoomMapper.toDiscoveredRooms(userInfo)).thenReturn(List.of(room));

        grpcServerService.listDevices(request, listDevicesResponseObserver);

        verify(listDevicesResponseObserver).onNext(Yandex.ListDevicesResponse.newBuilder()
                .addDevices(chandelier)
                .addRooms(room)
                .build());
        verify(listDevicesResponseObserver).onCompleted();
        verify(listDevicesResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should signal an error when the user info is read with a non-ok status")
    void shouldHandleApiErrorOnListDevices() {
        Yandex.ListDevicesRequest request = Yandex.ListDevicesRequest.getDefaultInstance();

        when(yandexRestClient.getUserInfo()).thenReturn(userInfoResponse("error"));

        grpcServerService.listDevices(request, listDevicesResponseObserver);

        ArgumentCaptor<YandexApiException> exceptionCaptor = ArgumentCaptor.forClass(YandexApiException.class);
        verify(listDevicesResponseObserver).onError(exceptionCaptor.capture());
        assertThat(exceptionCaptor.getValue().getStatusCode()).isEqualTo(200);
        assertThat(exceptionCaptor.getValue().getRequestId()).isEqualTo("req-42");

        verify(discoveredDeviceMapper, never()).toDiscoveredDevices(any());
        verify(discoveredRoomMapper, never()).toDiscoveredRooms(any());
        verify(listDevicesResponseObserver, never()).onNext(any());
        verify(listDevicesResponseObserver, never()).onCompleted();
    }

    @Test
    @DisplayName("Should pass an HTTP failure of the Yandex API on unchanged")
    void shouldPassClientFailureOnListDevices() {
        Yandex.ListDevicesRequest request = Yandex.ListDevicesRequest.getDefaultInstance();

        YandexApiException failure = new YandexApiException(500, "req-42", "Internal error");
        when(yandexRestClient.getUserInfo()).thenThrow(failure);

        grpcServerService.listDevices(request, listDevicesResponseObserver);

        verify(listDevicesResponseObserver).onError(failure);
        verify(listDevicesResponseObserver, never()).onNext(any());
        verify(listDevicesResponseObserver, never()).onCompleted();
    }

    @Test
    @DisplayName("Should signal an error when a mapper fails")
    void shouldHandleMapperFailureOnListDevices() {
        Yandex.ListDevicesRequest request = Yandex.ListDevicesRequest.getDefaultInstance();

        UserInfoResponse userInfo = userInfoResponse("ok");
        when(yandexRestClient.getUserInfo()).thenReturn(userInfo);

        IllegalStateException failure = new IllegalStateException("Unknown device type");
        when(discoveredDeviceMapper.toDiscoveredDevices(userInfo)).thenThrow(failure);

        grpcServerService.listDevices(request, listDevicesResponseObserver);

        verify(listDevicesResponseObserver).onError(failure);
        verify(listDevicesResponseObserver, never()).onNext(any());
        verify(listDevicesResponseObserver, never()).onCompleted();
    }

    @Test
    @DisplayName("Should read on=true from the on_off capability of the group")
    void shouldReportGroupAsOn() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setKind(Yandex.TargetKind.GROUP)
                .build();

        when(yandexRestClient.getGroupInfo(EXTERNAL_GROUP_ID))
                .thenReturn(groupResponse("ok", List.of(groupOnOff(new State("on", true)))));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onNext(Yandex.GetStateResponse.newBuilder().setOn(true).build());
        verify(getStateResponseObserver).onCompleted();
        verify(getStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should read on=true when the group reports no state value")
    void shouldReportGroupAsOnWhenStateValueIsNull() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setKind(Yandex.TargetKind.GROUP)
                .build();

        when(yandexRestClient.getGroupInfo(EXTERNAL_GROUP_ID))
                .thenReturn(groupResponse("ok", List.of(groupOnOff(new State("on", null)))));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onNext(Yandex.GetStateResponse.newBuilder().setOn(true).build());
        verify(getStateResponseObserver).onCompleted();
        verify(getStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should read on=true when the state value of the group is not a boolean")
    void shouldReportGroupAsOnWhenStateValueIsNotBoolean() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setKind(Yandex.TargetKind.GROUP)
                .build();

        when(yandexRestClient.getGroupInfo(EXTERNAL_GROUP_ID))
                .thenReturn(groupResponse("ok", List.of(groupOnOff(new State("on", "on")))));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onNext(Yandex.GetStateResponse.newBuilder().setOn(true).build());
        verify(getStateResponseObserver).onCompleted();
        verify(getStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should read on=false from the on_off capability of the group")
    void shouldReportGroupAsOff() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setKind(Yandex.TargetKind.GROUP)
                .build();

        when(yandexRestClient.getGroupInfo(EXTERNAL_GROUP_ID))
                .thenReturn(groupResponse("ok", List.of(groupOnOff(new State("on", false)))));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onNext(Yandex.GetStateResponse.newBuilder().setOn(false).build());
        verify(getStateResponseObserver).onCompleted();
        verify(getStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should signal an error when the group has no on_off capability")
    void shouldRejectGroupWithoutOnOffCapability() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setKind(Yandex.TargetKind.GROUP)
                .build();

        when(yandexRestClient.getGroupInfo(EXTERNAL_GROUP_ID))
                .thenReturn(groupResponse("ok", List.of()));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onError(any(IllegalArgumentException.class));
        verify(getStateResponseObserver, never()).onNext(any());
        verify(getStateResponseObserver, never()).onCompleted();
    }

    @Test
    @DisplayName("Should read on=true from the on_off capability of the device")
    void shouldReportDeviceAsOn() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setKind(Yandex.TargetKind.DEVICE)
                .build();

        when(yandexRestClient.getDeviceInfo(EXTERNAL_DEVICE_ID))
                .thenReturn(deviceResponse("ok", List.of(deviceOnOff(new State("on", true)))));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onNext(Yandex.GetStateResponse.newBuilder().setOn(true).build());
        verify(getStateResponseObserver).onCompleted();
        verify(getStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should read on=true when the device reports no state value")
    void shouldReportDeviceAsOnWhenStateValueIsNull() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setKind(Yandex.TargetKind.DEVICE)
                .build();

        when(yandexRestClient.getDeviceInfo(EXTERNAL_DEVICE_ID))
                .thenReturn(deviceResponse("ok", List.of(deviceOnOff(new State("on", null)))));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onNext(Yandex.GetStateResponse.newBuilder().setOn(true).build());
        verify(getStateResponseObserver).onCompleted();
        verify(getStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should read on=true when the state value of the device is not a boolean")
    void shouldReportDeviceAsOnWhenStateValueIsNotBoolean() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setKind(Yandex.TargetKind.DEVICE)
                .build();

        when(yandexRestClient.getDeviceInfo(EXTERNAL_DEVICE_ID))
                .thenReturn(deviceResponse("ok", List.of(deviceOnOff(new State("on", "on")))));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onNext(Yandex.GetStateResponse.newBuilder().setOn(true).build());
        verify(getStateResponseObserver).onCompleted();
        verify(getStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should read on=false from the on_off capability of the device")
    void shouldReportDeviceAsOff() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setKind(Yandex.TargetKind.DEVICE)
                .build();

        when(yandexRestClient.getDeviceInfo(EXTERNAL_DEVICE_ID))
                .thenReturn(deviceResponse("ok", List.of(deviceOnOff(new State("on", false)))));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onNext(Yandex.GetStateResponse.newBuilder().setOn(false).build());
        verify(getStateResponseObserver).onCompleted();
        verify(getStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should signal an error when the device has no on_off capability")
    void shouldRejectDeviceWithoutOnOffCapability() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setKind(Yandex.TargetKind.DEVICE)
                .build();

        when(yandexRestClient.getDeviceInfo(EXTERNAL_DEVICE_ID))
                .thenReturn(deviceResponse("ok", List.of()));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onError(any(IllegalArgumentException.class));
        verify(getStateResponseObserver, never()).onNext(any());
        verify(getStateResponseObserver, never()).onCompleted();
    }

    @Test
    @DisplayName("Should read on=true when the on_off capability of the group carries no state")
    void shouldReportGroupAsOnWhenStateIsMissing() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setKind(Yandex.TargetKind.GROUP)
                .build();

        when(yandexRestClient.getGroupInfo(EXTERNAL_GROUP_ID))
                .thenReturn(groupResponse("ok", List.of(groupOnOff(null))));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onNext(Yandex.GetStateResponse.newBuilder().setOn(true).build());
        verify(getStateResponseObserver).onCompleted();
        verify(getStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should read on=true when the on_off capability of the device carries no state")
    void shouldReportDeviceAsOnWhenStateIsMissing() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setKind(Yandex.TargetKind.DEVICE)
                .build();

        when(yandexRestClient.getDeviceInfo(EXTERNAL_DEVICE_ID))
                .thenReturn(deviceResponse("ok", List.of(deviceOnOff(null))));

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onNext(Yandex.GetStateResponse.newBuilder().setOn(true).build());
        verify(getStateResponseObserver).onCompleted();
        verify(getStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should signal an error when the group is read with a non-ok status")
    void shouldHandleGroupApiErrorOnGetState() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setKind(Yandex.TargetKind.GROUP)
                .build();

        when(yandexRestClient.getGroupInfo(EXTERNAL_GROUP_ID))
                .thenReturn(groupResponse("error", List.of(groupOnOff(new State("on", true)))));

        grpcServerService.getState(request, getStateResponseObserver);

        ArgumentCaptor<YandexApiException> exceptionCaptor = ArgumentCaptor.forClass(YandexApiException.class);
        verify(getStateResponseObserver).onError(exceptionCaptor.capture());
        assertThat(exceptionCaptor.getValue().getStatusCode()).isEqualTo(200);
        assertThat(exceptionCaptor.getValue().getRequestId()).isEqualTo("req-42");

        verify(getStateResponseObserver, never()).onNext(any());
        verify(getStateResponseObserver, never()).onCompleted();
    }

    @Test
    @DisplayName("Should signal an error when the device is read with a non-ok status")
    void shouldHandleDeviceApiErrorOnGetState() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setKind(Yandex.TargetKind.DEVICE)
                .build();

        when(yandexRestClient.getDeviceInfo(EXTERNAL_DEVICE_ID))
                .thenReturn(deviceResponse("error", List.of(deviceOnOff(new State("on", true)))));

        grpcServerService.getState(request, getStateResponseObserver);

        ArgumentCaptor<YandexApiException> exceptionCaptor = ArgumentCaptor.forClass(YandexApiException.class);
        verify(getStateResponseObserver).onError(exceptionCaptor.capture());
        assertThat(exceptionCaptor.getValue().getStatusCode()).isEqualTo(200);
        assertThat(exceptionCaptor.getValue().getRequestId()).isEqualTo("req-42");

        verify(getStateResponseObserver, never()).onNext(any());
        verify(getStateResponseObserver, never()).onCompleted();
    }

    @Test
    @DisplayName("Should pass an HTTP failure of the Yandex API on unchanged")
    void shouldPassClientFailureOnGetState() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setKind(Yandex.TargetKind.GROUP)
                .build();

        YandexApiException failure = new YandexApiException(500, "req-42", "Internal error");
        when(yandexRestClient.getGroupInfo(EXTERNAL_GROUP_ID)).thenThrow(failure);

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onError(failure);
        verify(getStateResponseObserver, never()).onNext(any());
        verify(getStateResponseObserver, never()).onCompleted();
    }

    @Test
    @DisplayName("Should signal an error on unsupported target kind")
    void shouldRejectUnsupportedTargetKindOnGetState() {
        Yandex.GetStateRequest request = Yandex.GetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setKind(Yandex.TargetKind.TARGET_KIND_UNSPECIFIED)
                .build();

        grpcServerService.getState(request, getStateResponseObserver);

        verify(getStateResponseObserver).onError(any(IllegalArgumentException.class));
        verify(yandexRestClient, never()).getGroupInfo(anyString());
        verify(yandexRestClient, never()).getDeviceInfo(anyString());
        verify(getStateResponseObserver, never()).onNext(any());
        verify(getStateResponseObserver, never()).onCompleted();
    }

    @Test
    @DisplayName("Should turn the group on and forward on=true to Yandex")
    void shouldTurnOnGroupSuccessfully() {
        Yandex.SetStateRequest request = Yandex.SetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setOn(true)
                .setKind(Yandex.TargetKind.GROUP)
                .build();

        DeviceGroupActionResponse response = new DeviceGroupActionResponse("req-42", "ok", List.of());
        when(yandexRestClient.sendGroupAction(any(DeviceGroupActionRequest.class), eq(EXTERNAL_GROUP_ID)))
                .thenReturn(response);

        grpcServerService.setState(request, setStateResponseObserver);

        ArgumentCaptor<DeviceGroupActionRequest> requestCaptor = ArgumentCaptor.forClass(DeviceGroupActionRequest.class);
        verify(yandexRestClient).sendGroupAction(requestCaptor.capture(), eq(EXTERNAL_GROUP_ID));
        assertThat(requestCaptor.getValue().actions().getFirst().state().value()).isEqualTo(true);

        verify(setStateResponseObserver).onNext(any());
        verify(setStateResponseObserver).onCompleted();
        verify(setStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should turn the group off and forward on=false to Yandex")
    void shouldTurnOffGroupSuccessfully() {
        Yandex.SetStateRequest request = Yandex.SetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setOn(false)
                .setKind(Yandex.TargetKind.GROUP)
                .build();

        DeviceGroupActionResponse response = new DeviceGroupActionResponse("req-42", "ok", List.of());
        when(yandexRestClient.sendGroupAction(any(DeviceGroupActionRequest.class), eq(EXTERNAL_GROUP_ID)))
                .thenReturn(response);

        grpcServerService.setState(request, setStateResponseObserver);

        ArgumentCaptor<DeviceGroupActionRequest> requestCaptor = ArgumentCaptor.forClass(DeviceGroupActionRequest.class);
        verify(yandexRestClient).sendGroupAction(requestCaptor.capture(), eq(EXTERNAL_GROUP_ID));
        assertThat(requestCaptor.getValue().actions().getFirst().state().value()).isEqualTo(false);

        verify(setStateResponseObserver).onNext(any());
        verify(setStateResponseObserver).onCompleted();
        verify(setStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should turn the device on and forward on=true to Yandex")
    void shouldTurnOnDeviceSuccessfully() {
        Yandex.SetStateRequest request = Yandex.SetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setOn(true)
                .setKind(Yandex.TargetKind.DEVICE)
                .build();

        DeviceActionResponse response = new DeviceActionResponse("req-42", "ok", List.of());
        when(yandexRestClient.sendDeviceAction(any(DeviceActionRequest.class)))
                .thenReturn(response);

        grpcServerService.setState(request, setStateResponseObserver);

        ArgumentCaptor<DeviceActionRequest> requestCaptor = ArgumentCaptor.forClass(DeviceActionRequest.class);
        verify(yandexRestClient).sendDeviceAction(requestCaptor.capture());
        assertThat(requestCaptor.getValue().devices().getFirst().actions().getFirst().state().value()).isEqualTo(true);

        verify(setStateResponseObserver).onNext(any());
        verify(setStateResponseObserver).onCompleted();
        verify(setStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should turn the device off and forward on=false to Yandex")
    void shouldTurnOffDeviceSuccessfully() {
        Yandex.SetStateRequest request = Yandex.SetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setOn(false)
                .setKind(Yandex.TargetKind.DEVICE)
                .build();

        DeviceActionResponse response = new DeviceActionResponse("req-42", "ok", List.of());
        when(yandexRestClient.sendDeviceAction(any(DeviceActionRequest.class)))
                .thenReturn(response);

        grpcServerService.setState(request, setStateResponseObserver);

        ArgumentCaptor<DeviceActionRequest> requestCaptor = ArgumentCaptor.forClass(DeviceActionRequest.class);
        verify(yandexRestClient).sendDeviceAction(requestCaptor.capture());
        assertThat(requestCaptor.getValue().devices().getFirst().actions().getFirst().state().value()).isEqualTo(false);

        verify(setStateResponseObserver).onNext(any());
        verify(setStateResponseObserver).onCompleted();
        verify(setStateResponseObserver, never()).onError(any());
    }

    @Test
    @DisplayName("Should signal an error when Yandex rejects the group action")
    void shouldHandleGroupApiErrorOnSetState() {
        Yandex.SetStateRequest request = Yandex.SetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_GROUP_ID)
                .setOn(true)
                .setKind(Yandex.TargetKind.GROUP)
                .build();

        DeviceGroupActionResponse response = new DeviceGroupActionResponse("req-42", "error", List.of());
        when(yandexRestClient.sendGroupAction(any(DeviceGroupActionRequest.class), eq(EXTERNAL_GROUP_ID)))
                .thenReturn(response);

        grpcServerService.setState(request, setStateResponseObserver);

        ArgumentCaptor<YandexApiException> exceptionCaptor = ArgumentCaptor.forClass(YandexApiException.class);
        verify(setStateResponseObserver).onError(exceptionCaptor.capture());
        assertThat(exceptionCaptor.getValue().getStatusCode()).isEqualTo(200);
        assertThat(exceptionCaptor.getValue().getRequestId()).isEqualTo("req-42");

        verify(setStateResponseObserver, never()).onNext(any());
        verify(setStateResponseObserver, never()).onCompleted();
    }

    @Test
    @DisplayName("Should signal an error when Yandex rejects the device action")
    void shouldHandleDeviceApiErrorOnSetState() {
        Yandex.SetStateRequest request = Yandex.SetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setOn(true)
                .setKind(Yandex.TargetKind.DEVICE)
                .build();

        DeviceActionResponse response = new DeviceActionResponse("req-42", "error", List.of());
        when(yandexRestClient.sendDeviceAction(any(DeviceActionRequest.class)))
                .thenReturn(response);

        grpcServerService.setState(request, setStateResponseObserver);

        ArgumentCaptor<YandexApiException> exceptionCaptor = ArgumentCaptor.forClass(YandexApiException.class);
        verify(setStateResponseObserver).onError(exceptionCaptor.capture());
        assertThat(exceptionCaptor.getValue().getStatusCode()).isEqualTo(200);
        assertThat(exceptionCaptor.getValue().getRequestId()).isEqualTo("req-42");

        verify(setStateResponseObserver, never()).onNext(any());
        verify(setStateResponseObserver, never()).onCompleted();
    }

    @Test
    @DisplayName("Should signal an error on unsupported target kind")
    void shouldRejectUnsupportedTargetKindOnSetState() {
        Yandex.SetStateRequest request = Yandex.SetStateRequest.newBuilder()
                .setExternalId(EXTERNAL_DEVICE_ID)
                .setOn(true)
                .setKind(Yandex.TargetKind.TARGET_KIND_UNSPECIFIED)
                .build();

        grpcServerService.setState(request, setStateResponseObserver);

        verify(setStateResponseObserver).onError(any(IllegalArgumentException.class));
        verify(yandexRestClient, never()).sendDeviceAction(any(DeviceActionRequest.class));
        verify(yandexRestClient, never()).sendGroupAction(any(DeviceGroupActionRequest.class), anyString());
        verify(setStateResponseObserver, never()).onNext(any());
        verify(setStateResponseObserver, never()).onCompleted();
    }

    private UserInfoResponse userInfoResponse(String status) {
        return new UserInfoResponse(
                "req-42",
                status,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of()
        );
    }

    private DeviceGroupResponse groupResponse(String status, List<GroupCapability> capabilities) {
        return new DeviceGroupResponse(
                status,
                "req-42",
                EXTERNAL_GROUP_ID,
                "Люстра",
                List.of(),
                "devices.types.light",
                "online",
                capabilities,
                List.of()
        );
    }

    private DeviceResponse deviceResponse(String status, List<DeviceCapability> capabilities) {
        return new DeviceResponse(
                status,
                "req-42",
                EXTERNAL_DEVICE_ID,
                "Лампа",
                List.of(),
                "Комната",
                null,
                null,
                "devices.types.light",
                "online",
                List.of(EXTERNAL_GROUP_ID),
                capabilities,
                List.of()
        );
    }

    private GroupCapability groupOnOff(State state) {
        return new GroupCapability(ON_OFF_CAPABILITY, true, Map.of(), state);
    }

    private DeviceCapability deviceOnOff(State state) {
        return new DeviceCapability(ON_OFF_CAPABILITY, true, true, Map.of(), state, null);
    }
}