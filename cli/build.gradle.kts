plugins { kotlin("jvm"); application }
kotlin { jvmToolchain(21) }
dependencies { implementation(project(":player")) }
application { mainClass.set("smarttube.cli.MainKt") }
