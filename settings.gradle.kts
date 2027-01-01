plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
rootProject.name = "bred"
include("common")
include("lexer")
include("parser")
include("analyzer")
include("tac")
include("c-backend")
include("typed-ast")
include("frontend")
