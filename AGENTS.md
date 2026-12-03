# Project instructions

## Build and test

- Use Java 21 and the Gradle wrapper in the repository root. Run `./gradlew build` for the whole project or `./gradlew :event-service:test` for one module. On Windows, use `./gradlew.bat`.
- Generate gRPC stubs with `./gradlew :grpc-api:generateProto` after changing `grpc-api/src/main/proto/yandex.proto`.
- Preserve the Mockito Java agent and test configuration that isolates MQTT and RabbitMQ. For coverage, run the full module test suite before reading its JaCoCo report.
- Use the `local` Spring profile for local development. See `NOTES.md` for setup and operations. Keep credentials in environment variables or local secret files.

## Where to look

- Start with `README.md` for the architecture and data-flow diagram, `settings.gradle` for modules, and `NOTES.md` for setup, deployment and hardware. Read the relevant section of `docs/architecture.md` for detailed design history and verify it against the current code.
- Arduino firmware lives under `arduino/`. For climate telemetry, trace MultiBox through ESP-01, RabbitMQ and `event-service` to MongoDB and Home Assistant. Check both ends of the serial protocol when changing it.
- RabbitMQ bindings are in `docker/rabbitmq/definitions.json`. MQTT topics under `home/` map to AMQP routing keys by replacing slashes with dots. Derive the device ID from the routing key. Keep queue and topic names in configuration.
- `event-service` persists events and publishes Home Assistant discovery and state. `presence-service` handles lamp automation and calls `yandex-service` over gRPC. `api-gateway` routes the REST API.
- For device logs, follow RabbitMQ's `device-logs` queue through `docker/vector/vector.yaml` to Loki. Treat a server log as evidence about that deployment. A local configuration check does not verify server behavior.

## Changes and documentation

- Use typed `@ConfigurationProperties` for application settings and Jackson 3 imports (`tools.jackson.*`) in Spring Boot code.
- When a requested change affects documented behavior, compare it with `README.md`, `NOTES.md`, and the project instructions. Suggest specific documentation changes if needed.
- When asked to diagnose or explain, work read-only unless the user also asks for a change. Before redeploying, account for `rabbitmq-init`, which recreates queues and can discard queued messages.
