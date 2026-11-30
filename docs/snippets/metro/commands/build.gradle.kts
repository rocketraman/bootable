plugins {
  kotlin("jvm")
  id("dev.zacsweers.metro")
}

// The command snippets, wired with Metro: each module's metro flavor. In-repo that's the module's `metroElements`
// configuration; a downstream consumer depends on the module's `-metro` artifact.
// A project of its own, with only the server's modules, as an application has: a -metro module's bindings join every
// graph in the compilation that discovers them. Here leader election's, for one, join the server's graph, but not the
// command's.
dependencies {
  implementation(project(":docs:snippets:common"))
  implementation(project(path = ":boot", configuration = "metroElements"))
  implementation(project(path = ":boot-config-hoplite", configuration = "metroElements"))
  implementation(project(path = ":boot-db-jdbc-sqlite", configuration = "metroElements"))
  implementation(project(path = ":boot-db-pool-hikari", configuration = "metroElements"))
  implementation(project(path = ":boot-db-flyway", configuration = "metroElements"))
  implementation(project(path = ":boot-db-exposed", configuration = "metroElements"))
  implementation(project(path = ":boot-leader-k8s", configuration = "metroElements"))
  implementation(project(path = ":boot-client-http-ktor", configuration = "metroElements"))
  implementation(project(":boot-client-http-ktor-cio"))
  implementation(project(":boot-server-http-ktor-cio"))
  testImplementation(project(":boot-test"))
}
