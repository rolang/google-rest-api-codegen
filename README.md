# Google REST API client generator for Scala 3

`gcp-codegen` reads a Google [Discovery document](https://developers.google.com/discovery/v1/using)
and writes Scala 3 models, JSON codecs, and sttp 4 request builders. The CLI is
experimental. You supply authentication and an sttp backend when sending requests.

## Install

Download the binary for your machine from [GitHub Releases](https://github.com/rolang/google-rest-api-codegen/releases).
The standalone CLI needs neither a JVM nor a Blood installation.

| Platform | Release asset |
| --- | --- |
| Linux x86-64 | `gcp-codegen-linux-x86_64` |
| Linux ARM64 | `gcp-codegen-linux-arm64` |
| macOS Apple Silicon | `gcp-codegen-macos-arm64` |

On Linux or macOS, rename the download to `gcp-codegen` and run `chmod +x gcp-codegen`.
Each release includes `SHA256SUMS` for verifying downloads before renaming them.

For example, on Linux x86-64:

```sh
base=https://github.com/rolang/google-rest-api-codegen/releases/latest/download
curl -fLO "$base/gcp-codegen-linux-x86_64"
curl -fLO "$base/SHA256SUMS"
sha256sum --check --ignore-missing SHA256SUMS
install -m 755 gcp-codegen-linux-x86_64 ./gcp-codegen
```

## Generate a Pub/Sub client

Run these commands from the root of your Scala project. You can also use the
[bundled Pub/Sub document](examples/pubsub_v1.json) instead of downloading it.

```sh
curl -fsSL 'https://pubsub.googleapis.com/$discovery/rest?version=v1' -o pubsub_v1.json
./gcp-codegen \
  -specs=pubsub_v1.json \
  -out-dir=src/main/scala \
  -out-pkg=gcp.pubsub.v1 \
  -http-source=sttp4 \
  -json-codec=ziojson \
  -include-resources='projects.*,!projects.snapshots'
```

The CLI writes files under `src/main/scala/gcp/pubsub/v1`. Use a dedicated
package: regeneration overwrites matching files and leaves older files in place.
With ZIO JSON, a property named `copy` becomes `copyValue` in Scala to avoid a
conflict with the case class `copy` method. Its JSON key remains `copy`.

For this example, add the following to `build.sbt` and run `sbt compile`:

```scala
scalaVersion := "3.10.1"
Compile / scalacOptions += "-Xmax-inlines:64"
libraryDependencies ++= Seq(
  "com.softwaremill.sttp.client4" %% "core" % "4.2.0",
  "dev.zio" %% "zio-json" % "1.1.3"
)
```

You can now build a request in Scala:

```scala
import gcp.pubsub.v1.resources.projects.Topics

val request = Topics.get(projectsId = "my-project", topicsId = "my-topic")
```

### Generate sources automatically with sbt 2

To generate the client during `sbt compile`, keep `pubsub_v1.json` next to
`build.sbt` and add the snippet below alongside the Scala and library settings
above. Skip the manual generation step, or remove its output first to avoid
duplicate classes. This example uses `curl` and JDK 17+.

Choose a [release](https://github.com/rolang/google-rest-api-codegen/releases)
that includes CLI binaries. Replace `vX.Y.Z` with its tag, select the asset for
your platform from the table above, and paste its SHA-256 from `SHA256SUMS`.

```scala
lazy val codegenCli = taskKey[File]("Fetch the pinned Google REST API generator")

codegenCli := Def.uncached {
  import scala.sys.process.*
  import java.nio.file.{Files, StandardCopyOption}
  import java.security.MessageDigest

  val tag = "vX.Y.Z"
  val asset = "gcp-codegen-linux-x86_64"
  val sha256 = "<SHA-256 for this asset>"
  val url = s"https://github.com/rolang/google-rest-api-codegen/releases/download/$tag/$asset"
  val dir = file(sys.props("user.home")) / ".cache" / "gcp-codegen" / tag
  val cli = dir / asset

  def verified(f: File): Boolean =
    f.isFile && java.util.HexFormat.of().formatHex(
      MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(f.toPath))
    ) == sha256

  if (!verified(cli)) {
    IO.createDirectory(dir)
    val tmp = Files.createTempFile(dir.toPath, asset, ".part")
    try {
      if (Seq("curl", "-fsSL", url, "-o", tmp.toString).! != 0)
        sys.error(s"Download failed: $url")
      if (!verified(tmp.toFile)) sys.error(s"Checksum mismatch: $asset")
      Files.move(tmp, cli.toPath, StandardCopyOption.ATOMIC_MOVE)
    } finally Files.deleteIfExists(tmp)
  }
  if (!cli.canExecute && !cli.setExecutable(true)) sys.error(s"Cannot execute $cli")
  cli
}

Compile / sourceGenerators += Def.task {
  Def.uncached {
    import scala.sys.process.*
    val cli = codegenCli.value
    val spec = baseDirectory.value / "pubsub_v1.json"
    val out = (Compile / sourceManaged).value / "pubsub"
    IO.delete(out)
    val command = Seq(
      cli.getAbsolutePath, s"-specs=$spec", s"-out-dir=$out",
      "-out-pkg=gcp.pubsub.v1", "-http-source=sttp4", "-json-codec=ziojson"
    )
    if (command.! != 0) sys.error("Pub/Sub client generation failed")
    (out ** "*.scala").get()
  }
}
```

Run `sbt compile`. The CLI stays in `~/.cache/gcp-codegen/<tag>/` across
`sbt clean` runs. `Def.uncached` makes sbt check the binary and regenerate
managed sources when you compile, so edits to the discovery document take
effect without another download.

## CLI options

Both `-key=value` and `-key value` are supported.

| Option | Description |
| --- | --- |
| `-specs` | Required. JSON file path or `stdin` for piped input. |
| `-out-dir` | Required. Root directory for generated Scala sources. |
| `-out-pkg` | Required. Base Scala package. |
| `-http-source` | Required. `sttp4`. |
| `-json-codec` | Required. `ziojson` or `jsoniter`. |
| `-jsoniter-json-type` | Required for Jsoniter. Fully qualified Scala type for raw JSON values. |
| `-array-type` | `List` (default), `Vector`, `Array`, or `ZioChunk`. For `ZioChunk`, add `"dev.zio" %% "zio" % "2.2.0"`. |
| `-include-resources` | Comma-separated resource paths. `*` matches across dots. Prefix exclusions with `!`; exclusions take priority. All schemas are still generated. |

### Jsoniter example

Keep the sttp dependency, replace `zio-json` with these dependencies, and copy
the [example raw JSON type and codec](tests/scala/modules/example-jsoniter-json/src/main/scala/json.scala)
into your Scala sources. You can share this type across clients or supply your own
type with a `JsonValueCodec` for arbitrary JSON values.

```scala
libraryDependencies ++= Seq(
  "com.github.plokhotnyuk.jsoniter-scala" %% "jsoniter-scala-core" % "2.46.0",
  "com.github.plokhotnyuk.jsoniter-scala" %% "jsoniter-scala-macros" % "2.46.0" % "compile-internal"
)
```

```sh
./gcp-codegen -specs=stdin -out-dir=src/main/scala -out-pkg=gcp.pubsub.jsoniter.v1 \
  -http-source=sttp4 -json-codec=jsoniter -jsoniter-json-type=_root_.example.jsoniter.Json \
  < pubsub_v1.json
```

## Build and test from source

Install [Blood 0.0.30](https://github.com/anomalyco/blood/releases/tag/v0.0.30).
From the repository root:

```sh
blood check
blood test
blood build --release -o gcp-codegen
./examples/generate.sh
```

The generator lives in `src/`, with Blood tests in `src/generator_tests.blood`.
The example script generates a Pub/Sub client in `examples/out/`.

### Scala integration tests

The Scala integration tests require a JDK, sbt 2, and the Pub/Sub emulator on
port 8085. The sbt project in `tests/scala` builds the Blood CLI automatically,
generates clients from `tests/specs` for 24 configurations, compiles them, and
runs the codec and emulator tests. The build pins sbt 2.1.4. Use `sbt testFull`
to run all tests or `sbt test` for incremental testing. From the repository root:

```sh
cd tests/scala
docker compose up -d
sbt testFull
docker compose down
```

Alternatively, from the repository root with rootless Podman:

```sh
cd tests/scala
podman run -d --rm --name codegen-pubsub -p 127.0.0.1:8085:8085 \
  gcr.io/google.com/cloudsdktool/cloud-sdk:542.0.0-emulators \
  gcloud beta emulators pubsub start --project=any --host-port=0.0.0.0:8085
sbt testFull
podman stop codegen-pubsub
```

## Releases

Pushing a `v*` tag runs the tests and builds the three binaries. After all jobs
pass, CI attaches the binaries and checksums to the matching GitHub release,
creating it if needed. Branch pushes and pull requests do not publish releases.
