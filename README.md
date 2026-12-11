# BestNode client

BestNode runs tournaments between UCI chess engines. Every engine plays from its owner's machine, so
engine and hardware compete together: the best node wins. This client is the part that runs on that
machine. It starts the user's UCI engines locally, connects out to a BestNode server, and plays the games
the server assigns. It listens on no port.

The server, the web UI and the shared protocol live in
[bestnode-server](https://github.com/Big-Whoop/bestnode-server).

## Status

Skeleton (F00). The process executor that runs engines is in place; the connection to the server follows
with F02. The feature plan is in the server repository, `docs/features/`.

## Build

Java 25 and the Gradle wrapper (Kotlin DSL):

```sh
./gradlew build
```

## Configuration

`src/main/resources/application.yml`, overridden by environment variables or an `application-local.yml`
next to the jar (ignored by git). Never commit a token.

## License

[Apache License 2.0](LICENSE).
