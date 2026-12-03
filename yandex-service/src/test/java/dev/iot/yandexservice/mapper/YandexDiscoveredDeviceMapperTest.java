package dev.iot.yandexservice.mapper;

import dev.iot.yandexservice.dto.Device;
import dev.iot.yandexservice.dto.Group;
import dev.iot.yandexservice.dto.UserInfoResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import yandex.Yandex;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class YandexDiscoveredDeviceMapperTest {

    private static final String GROUP_ID = "chandelier-123";
    private static final String OTHER_GROUP_ID = "chandelier-456";
    private static final String SOCKET_GROUP_ID = "sockets-123";
    private static final String DEVICE_ID = "device-123";
    private static final String SECOND_DEVICE_ID = "device-456";
    private static final String THIRD_DEVICE_ID = "device-789";
    private static final String SENSOR_ID = "sensor-123";
    private static final String SOCKET_ID = "socket-123";
    private static final String ROOM_ID = "room-123";
    private static final String OTHER_ROOM_ID = "room-456";

    private YandexDiscoveredDeviceMapper yandexDiscoveredDeviceMapper;

    @BeforeEach
    void setUp() {
        yandexDiscoveredDeviceMapper = new YandexDiscoveredDeviceMapper();
    }

    @Test
    @DisplayName("Should return nothing when the Yandex account holds no devices and no groups")
    void shouldReturnNothingWhenAccountIsEmpty() {
        UserInfoResponse userInfo = userInfo(List.of(), List.of());

        List<Yandex.DiscoveredDevice> discovered = yandexDiscoveredDeviceMapper.toDiscoveredDevices(userInfo);

        assertThat(discovered).isEmpty();
    }

    @Test
    @DisplayName("Should map a lamp with its room and group")
    void shouldReturnDiscoveredLampWithRoomAndGroup() {
        UserInfoResponse userInfo = userInfo(
                List.of(),
                List.of(lamp(DEVICE_ID, "Лампа", ROOM_ID, List.of(GROUP_ID))));

        List<Yandex.DiscoveredDevice> discovered = yandexDiscoveredDeviceMapper.toDiscoveredDevices(userInfo);

        assertThat(discovered).containsExactly(Yandex.DiscoveredDevice.newBuilder()
                .setExternalId(DEVICE_ID)
                .setType(Yandex.DeviceType.LAMP)
                .setName("Лампа")
                .setRoomExternalId(ROOM_ID)
                .setKind(Yandex.TargetKind.DEVICE)
                .addGroupExternalIds(GROUP_ID)
                .build());
    }

    @Test
    @DisplayName("Should map a lamp that has no room and no groups")
    void shouldReturnDiscoveredLampWithoutRoomAndGroups() {
        UserInfoResponse userInfo = userInfo(
                List.of(),
                List.of(lamp(DEVICE_ID, "Лампа", null, null)));

        List<Yandex.DiscoveredDevice> discovered = yandexDiscoveredDeviceMapper.toDiscoveredDevices(userInfo);

        assertThat(discovered).containsExactly(Yandex.DiscoveredDevice.newBuilder()
                .setExternalId(DEVICE_ID)
                .setType(Yandex.DeviceType.LAMP)
                .setName("Лампа")
                .setRoomExternalId("")
                .setKind(Yandex.TargetKind.DEVICE)
                .addAllGroupExternalIds(List.of())
                .build());
    }

    @Test
    @DisplayName("Should skip a device of an unsupported type and keep the lamp")
    void shouldSkipDeviceOfUnsupportedType() {
        UserInfoResponse userInfo = userInfo(
                List.of(),
                List.of(
                        sensor(SENSOR_ID, "Датчик", ROOM_ID),
                        lamp(DEVICE_ID, "Лампа", ROOM_ID, List.of(GROUP_ID))));

        List<Yandex.DiscoveredDevice> discovered = yandexDiscoveredDeviceMapper.toDiscoveredDevices(userInfo);

        assertThat(discovered).containsExactly(Yandex.DiscoveredDevice.newBuilder()
                .setExternalId(DEVICE_ID)
                .setType(Yandex.DeviceType.LAMP)
                .setName("Лампа")
                .setRoomExternalId(ROOM_ID)
                .setKind(Yandex.TargetKind.DEVICE)
                .addGroupExternalIds(GROUP_ID)
                .build());
    }

    @Test
    @DisplayName("Should map a group before its devices and take the room from the device")
    void shouldReturnDiscoveredGroupBeforeItsDevices() {
        UserInfoResponse userInfo = userInfo(
                List.of(lampGroup(GROUP_ID, "Люстра", List.of(DEVICE_ID))),
                List.of(lamp(DEVICE_ID, "Лампа", ROOM_ID, List.of(GROUP_ID))));

        List<Yandex.DiscoveredDevice> discovered = yandexDiscoveredDeviceMapper.toDiscoveredDevices(userInfo);

        assertThat(discovered).containsExactly(
                Yandex.DiscoveredDevice.newBuilder()
                        .setExternalId(GROUP_ID)
                        .setType(Yandex.DeviceType.LAMP)
                        .setName("Люстра")
                        .setRoomExternalId(ROOM_ID)
                        .setKind(Yandex.TargetKind.GROUP)
                        .addAllGroupExternalIds(List.of())
                        .build(),
                Yandex.DiscoveredDevice.newBuilder()
                        .setExternalId(DEVICE_ID)
                        .setType(Yandex.DeviceType.LAMP)
                        .setName("Лампа")
                        .setRoomExternalId(ROOM_ID)
                        .setKind(Yandex.TargetKind.DEVICE)
                        .addGroupExternalIds(GROUP_ID)
                        .build());
    }

    @Test
    @DisplayName("Should leave the group without a room when none of its devices has one")
    void shouldReturnDiscoveredGroupWithoutRoom() {
        UserInfoResponse userInfo = userInfo(
                List.of(lampGroup(GROUP_ID, "Люстра", List.of(DEVICE_ID))),
                List.of(lamp(DEVICE_ID, "Лампа", null, List.of(GROUP_ID))));

        List<Yandex.DiscoveredDevice> discovered = yandexDiscoveredDeviceMapper.toDiscoveredDevices(userInfo);

        assertThat(roomOfGroup(discovered, GROUP_ID)).isEmpty();
    }

    @Test
    @DisplayName("Should take the group room only from a device that belongs to it")
    void shouldIgnoreRoomsOfDevicesOutsideTheGroup() {
        UserInfoResponse userInfo = userInfo(
                List.of(
                        lampGroup(GROUP_ID, "Люстра", List.of(DEVICE_ID)),
                        lampGroup(OTHER_GROUP_ID, "Другая люстра", List.of(SECOND_DEVICE_ID))),
                List.of(
                        lamp(THIRD_DEVICE_ID, "Лампа без групп", OTHER_ROOM_ID, null),
                        lamp(SECOND_DEVICE_ID, "Лампа другой люстры", OTHER_ROOM_ID, List.of(OTHER_GROUP_ID)),
                        lamp(DEVICE_ID, "Лампа", ROOM_ID, List.of(GROUP_ID))));

        List<Yandex.DiscoveredDevice> discovered = yandexDiscoveredDeviceMapper.toDiscoveredDevices(userInfo);

        assertThat(roomOfGroup(discovered, GROUP_ID)).isEqualTo(ROOM_ID);
    }

    @Test
    @DisplayName("Should skip a device without a room while resolving the group room")
    void shouldTakeGroupRoomFromTheFirstDeviceThatHasOne() {
        UserInfoResponse userInfo = userInfo(
                List.of(lampGroup(GROUP_ID, "Люстра", List.of(SECOND_DEVICE_ID, DEVICE_ID))),
                List.of(
                        lamp(SECOND_DEVICE_ID, "Лампа без комнаты", null, List.of(GROUP_ID)),
                        lamp(DEVICE_ID, "Лампа", ROOM_ID, List.of(GROUP_ID))));

        List<Yandex.DiscoveredDevice> discovered = yandexDiscoveredDeviceMapper.toDiscoveredDevices(userInfo);

        assertThat(roomOfGroup(discovered, GROUP_ID)).isEqualTo(ROOM_ID);
    }

    @Test
    @DisplayName("Should skip a group of an unsupported type and keep the lamp group")
    void shouldSkipGroupOfUnsupportedType() {
        UserInfoResponse userInfo = userInfo(
                List.of(
                        socketGroup(SOCKET_GROUP_ID, "Розетки", List.of(SOCKET_ID)),
                        lampGroup(GROUP_ID, "Люстра", List.of(DEVICE_ID))),
                List.of(
                        socket(SOCKET_ID, "Розетка", ROOM_ID, List.of(SOCKET_GROUP_ID)),
                        lamp(DEVICE_ID, "Лампа", ROOM_ID, List.of(GROUP_ID))));

        List<Yandex.DiscoveredDevice> discovered = yandexDiscoveredDeviceMapper.toDiscoveredDevices(userInfo);

        assertThat(discovered).extracting(Yandex.DiscoveredDevice::getExternalId)
                .containsExactly(GROUP_ID, DEVICE_ID);
    }

    private String roomOfGroup(List<Yandex.DiscoveredDevice> discovered, String groupId) {
        return discovered.stream()
                .filter(device -> device.getKind() == Yandex.TargetKind.GROUP)
                .filter(device -> groupId.equals(device.getExternalId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No discovered group " + groupId))
                .getRoomExternalId();
    }

    private Device lamp(String id, String name, String room, List<String> groups) {
        return new Device(
                id,
                name,
                List.of(),
                room,
                null,
                null,
                "devices.types.light",
                groups,
                List.of(),
                List.of(),
                null
        );
    }

    private Device sensor(String id, String name, String room) {
        return new Device(
                id,
                name,
                List.of(),
                room,
                null,
                null,
                "devices.types.sensor",
                List.of(),
                List.of(),
                List.of(),
                null
        );
    }

    private Device socket(String id, String name, String room, List<String> groups) {
        return new Device(
                id,
                name,
                List.of(),
                room,
                null,
                null,
                "devices.types.socket",
                groups,
                List.of(),
                List.of(),
                null
        );
    }

    private Group lampGroup(String id, String name, List<String> deviceIds) {
        return new Group(
                id,
                name,
                List.of(),
                "devices.types.light",
                List.of(),
                deviceIds,
                null
        );
    }

    private Group socketGroup(String id, String name, List<String> deviceIds) {
        return new Group(
                id,
                name,
                List.of(),
                "devices.types.socket",
                List.of(),
                deviceIds,
                null
        );
    }

    private UserInfoResponse userInfo(List<Group> groups, List<Device> devices) {
        return new UserInfoResponse(
                "req-42",
                "ok",
                List.of(),
                groups,
                devices,
                List.of(),
                List.of()
        );
    }
}