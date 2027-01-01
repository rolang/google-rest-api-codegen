ThisBuild / scalaVersion := "3.8.3"
ThisBuild / publish / skip := true

lazy val testSettings = Seq(
  Compile / scalacOptions ++= Seq("-Xmax-inlines:64"),
  scalacOptions -= "-Xfatal-warnings"
)

val sttpClient4Version = "4.0.13"

val zioVersion = "2.1.23"

val zioJsonVersion = "0.8.0"

val jsoniterVersion = "2.38.12"

val munitVersion = "1.2.1"

addCommandAlias("fmt", "all scalafmtSbt scalafmt test:scalafmt")

lazy val root = (project in file("."))
  .aggregate(exampleJsoniterJson)
  .aggregate(testProjects.componentProjects.map(p => LocalProject(p.id)) *)

// for supporting code inspection / testing of generated code via test_gen.sh script
lazy val testLocal = (project in file("test-local"))
  .dependsOn(exampleJsoniterJson)
  .settings(
    libraryDependencies ++= Seq(
      "com.softwaremill.sttp.client4" %% "core" % sttpClient4Version,
      "com.github.plokhotnyuk.jsoniter-scala" %% "jsoniter-scala-core" % jsoniterVersion,
      "com.github.plokhotnyuk.jsoniter-scala" %% "jsoniter-scala-macros" % jsoniterVersion % "compile-internal",
      "dev.zio" %% "zio-json" % zioJsonVersion,
      "dev.zio" %% "zio" % zioVersion
    )
  )

lazy val exampleJsoniterJson = project
  .in(file("modules/example-jsoniter-json/shared"))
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
buildCliBinary := {
  import scala.sys.process._
  val cliBinFile = target.value / (if (scala.util.Properties.isWin) "gcp-codegen.exe" else "gcp-codegen")
  IO.createDirectory(cliBinFile.getParentFile)
  val build = Process(Seq("blood", "build", "-o", cliBinFile.getAbsolutePath), file("modules/generator"))
  if (build.! != 0) sys.error("Blood generator build failed")
  cliBinFile
}

def codegenTask(
    specs: (String, String),
    httpSource: String,
    jsonCodec: String,
    arrayType: String
) = Def.taskDyn {
  val logger = streams.value.log
  val cliBin = (LocalRootProject / buildCliBinary).value

  Def.task {
    val (apiName, apiVersion) = specs

    val outDir = (Compile / sourceManaged).value
    val outPathRel = outDir.relativeTo(new File(".")).map(_.getPath()).getOrElse("")
    val outSrcDir = outDir / "scala"

    @scala.annotation.tailrec
    def listFilesRec(dir: List[File], res: List[File]): List[File] =
      dir match {
        case x :: xs =>
          val (dirs, files) = IO.listFiles(x).toList.partition(_.isDirectory())
          listFilesRec(dirs ::: xs, files ::: res)
        case Nil => res
      }

    import sys.process.*
    logger.info(s"Generating test sources")

    def resourcePath(resource: String) =
      s"modules/test-resources/src/main/resources/$resource"

    IO.delete(outSrcDir)
    IO.createDirectory(outSrcDir)

    val basePkgName = s"gcp.$apiName.$apiVersion.${httpSource}_${jsonCodec}_${arrayType}".toLowerCase()

    val errs = scala.collection.mutable.ListBuffer.empty[String]
    (List(
      cliBin.getAbsolutePath,
      s"-specs=${resourcePath(s"${apiName}_$apiVersion.json")}",
      s"-out-dir=${outSrcDir.getPath()}",
      s"-out-pkg=$basePkgName",
      s"-http-source=$httpSource",
      s"-json-codec=$jsonCodec",
      s"-array-type=$arrayType",
      s"-jsoniter-json-type=_root_.example.jsoniter.Json"
    ) ! ProcessLogger(l => logger.info(l), e => errs += e)) match {
      case 0 => ()
      case c => throw new InterruptedException(s"Failure on code generation: ${errs.mkString("\n")}")
    }

    val files = listFilesRec(List(outDir), Nil)
    IO.delete(outDir / ".scala-build")
    files
  }
}
