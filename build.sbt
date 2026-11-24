// Builds BOOM and rocket-chip from the submodules, with the versions that
// Chipyard 1.15.0 pins (see README.md), and the tops in src/.

val chiselVersion = "6.7.0"

ThisBuild / scalaVersion := "2.13.16"
ThisBuild / version      := "0.1.0"

lazy val commonSettings = Seq(
  scalacOptions ++= Seq(
    "-deprecation",
    "-unchecked",
    "-Ytasty-reader",
    "-Ymacro-annotations"),
  libraryDependencies ++= Seq(
    "com.lihaoyi" %% "sourcecode" % "0.3.1",
    "org.scala-lang" % "scala-reflect" % scalaVersion.value),
)

lazy val chiselSettings = Seq(
  libraryDependencies ++= Seq(
    "org.chipsalliance" %% "chisel" % chiselVersion,
    "org.apache.commons" % "commons-lang3" % "3.12.0",
    "org.apache.commons" % "commons-text" % "1.9"),
  addCompilerPlugin("org.chipsalliance" % "chisel-plugin" % chiselVersion cross CrossVersion.full),
)

// A project whose sources are under <dir>/src/main/{scala,resources}.
def srcProject(name: String, dir: File): Project =
  Project(id = name, base = dir / "src")
    .settings(
      Compile / scalaSource := baseDirectory.value / "main" / "scala",
      Compile / resourceDirectory := baseDirectory.value / "main" / "resources")

lazy val cde = (project in file("cde"))
  .settings(commonSettings)
  .settings(Compile / scalaSource := baseDirectory.value / "cde/src/chipsalliance/rocketchip")

lazy val diplomacy = srcProject("diplomacy", file("diplomacy/diplomacy"))
  .dependsOn(cde)
  .settings(commonSettings, chiselSettings)
  .settings(Compile / scalaSource := baseDirectory.value / "diplomacy")

lazy val hardfloat = srcProject("hardfloat", file("hardfloat/hardfloat"))
  .settings(commonSettings, chiselSettings)

lazy val rocketMacros = (project in file("rocket-chip/macros"))
  .settings(commonSettings)

lazy val rocketchip = srcProject("rocketchip", file("rocket-chip"))
  .dependsOn(hardfloat, rocketMacros, diplomacy, cde)
  .settings(commonSettings, chiselSettings)
  .settings(libraryDependencies ++= Seq(
    "com.lihaoyi" %% "mainargs" % "0.5.0",
    "org.json4s" %% "json4s-jackson" % "4.0.5",
    "org.scala-graph" %% "graph-core" % "1.13.5"))

lazy val pmuSchema = (project in file("pmu/schema"))
  .settings(commonSettings)
  .settings(libraryDependencies += "com.lihaoyi" %% "ujson" % "3.1.0")

lazy val pmu = (project in file("pmu"))
  .dependsOn(cde, pmuSchema)
  .settings(commonSettings, chiselSettings)

lazy val pmuTilelink = (project in file("pmu/tilelink"))
  .dependsOn(pmu, rocketchip)
  .settings(commonSettings, chiselSettings)

lazy val boom = srcProject("boom", file("boom"))
  .dependsOn(rocketchip, pmu, pmuTilelink)
  .settings(commonSettings, chiselSettings)

lazy val boomSrc = (project in file("."))
  .dependsOn(rocketchip, boom)
  .settings(commonSettings, chiselSettings)
