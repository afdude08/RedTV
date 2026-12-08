plugins { kotlin("jvm"); application }
kotlin { jvmToolchain(21) }
dependencies { implementation(project(":engine")) }
application { mainClass.set("smarttube.cli.MainKt") }
