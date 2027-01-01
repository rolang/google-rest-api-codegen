scalaVersion := "3.10.1"
publish / skip := true

lazy val testSettings = Seq(
  Compile / scalacOptions ++= Seq("-Xmax-inlines:64"),
  scalacOptions -= "-Xfatal-warnings"
)

val sttpClient4Version = "4.2.0"

val zioVersion = "2.2.0"

val zioJsonVersion = "1.1.3"

val jsoniterVersion = "2.46.0"

val munitVersion = "1.3.7"

addCommandAlias("fmt", "all scalafmtSbt scalafmt Test/scalafmt")

lazy val root = (project in file("."))
  .aggregate(exampleJsoniterJson)
  .aggregate(testProjects.componentProjects.map(p => LocalProject(p.id)) *)

lazy val exampleJsoniterJson = project
  .in(file("modules/example-jsoniter-json"))
  .settings(
    libraryDependencies ++= Seq(
      "com.github.plokhotnyuk.jsoniter-scala" %% "jsoniter-scala-core" % jsoniterVersion,
      "com.github.plokhotnyuk.jsoniter-scala" %% "jsoniter-scala-macros" % jsoniterVersion % "compile-internal"
    )
  )

def dependencyByConfig(httpSource: String, jsonCodec: String, arrayType: String): Seq[ModuleID] = {
  (httpSource match {
    case "Sttp4" => Seq("com.softwaremill.sttp.client4" %% "core" % sttpClient4Version)
    case other   => throw new InterruptedException(s"Invalid http source: $other")
  }) ++ (jsonCodec match {
    case "Jsoniter" =>
      Seq(
        "com.github.plokhotnyuk.jsoniter-scala" %% "jsoniter-scala-core" % jsoniterVersion,
        "com.github.plokhotnyuk.jsoniter-scala" %% "jsoniter-scala-macros" % jsoniterVersion % "compile-internal"
      )
    case "ZioJson" => Seq("dev.zio" %% "zio-json" % zioJsonVersion)
    case other     => throw new InterruptedException(s"Invalid json codec: $other")
  }) ++ (arrayType match {
    case "ZioChunk"                  => Seq("dev.zio" %% "zio" % zioVersion)
    case "List" | "Vector" | "Array" => Nil
    case other                       => throw new InterruptedException(s"Invalid array type: $other")
  })
}

lazy val testProjects: CompositeProject = new CompositeProject {
  override def componentProjects: Seq[Project] =
    for {
      (apiName, apiVersion) <- Seq(
        "pubsub" -> "v1",
        "storage" -> "v1",
        "aiplatform" -> "v1",
        "iamcredentials" -> "v1",
        "redis" -> "v1",
        "sheets" -> "v4"
      )
      httpSource <- Seq("Sttp4")
      jsonCodec <- Seq("ZioJson", "Jsoniter")
      arrayType <- Seq("ZioChunk", "List")
      id = s"test-$apiName-$apiVersion-${httpSource}-${jsonCodec}-${arrayType}".toLowerCase()
    } yield {
      val p = Project
        .apply(
          id = id,
          base = file("modules") / id
        )
        .settings(testSettings)
        .settings(
          Compile / sourceGenerators += codegenTask(
            apiName -> apiVersion,
            httpSource,
            jsonCodec,
            arrayType
          ),
          libraryDependencies ++= Seq(
            "org.scalameta" %% "munit" % munitVersion % Test,
            "com.github.plokhotnyuk.jsoniter-scala" %% "jsoniter-scala-macros" % jsoniterVersion % Test
          ) ++ dependencyByConfig(httpSource = httpSource, jsonCodec = jsonCodec, arrayType = arrayType)
        )

      if (jsonCodec == "Jsoniter") {
        p.dependsOn(exampleJsoniterJson)
      } else {
        p
      }
    }
}

lazy val buildCliBinary = taskKey[File]("Build the Blood generator used by the Scala tests")
// Blood sources and discovery documents are external inputs to sbt's task cache.
LocalRootProject / buildCliBinary := Def.uncached {
  import scala.sys.process.*
  val cliBinFile = target.value / "gcp-codegen"
  IO.createDirectory(cliBinFile.getParentFile)
  val repoRoot = baseDirectory.value.getParentFile.getParentFile
  val build = Process(Seq("blood", "build", "-o", cliBinFile.getAbsolutePath), repoRoot)
  if (build.! != 0) sys.error("Blood generator build failed")
  cliBinFile
}

def codegenTask(
    specs: (String, String),
    httpSource: String,
    jsonCodec: String,
    arrayType: String
) = Def.task {
  Def.uncached {
    import scala.sys.process.*
    val logger = streams.value.log
    val cliBin = (LocalRootProject / buildCliBinary).value
    val (apiName, apiVersion) = specs
    val spec = (LocalRootProject / baseDirectory).value.getParentFile / "specs" / s"${apiName}_$apiVersion.json"
    val out = (Compile / sourceManaged).value / "scala"
    val pkg = s"gcp.$apiName.$apiVersion.${httpSource}_${jsonCodec}_${arrayType}".toLowerCase()

    IO.delete(out)
    val command = Seq(
      cliBin.getAbsolutePath,
      s"-specs=$spec",
      s"-out-dir=$out",
      s"-out-pkg=$pkg",
      s"-http-source=$httpSource",
      s"-json-codec=$jsonCodec",
      s"-array-type=$arrayType",
      "-jsoniter-json-type=_root_.example.jsoniter.Json"
    )
    if ((command ! ProcessLogger(l => logger.info(l), e => logger.error(e))) != 0)
      sys.error(s"Failed to generate $pkg")
    (out ** "*.scala").get()
  }
}
