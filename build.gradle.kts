// Root Gradle build file for drone-trainer

tasks.register("run") {
    group = "compose desktop"
    description = "Runs the Compose Desktop application"
    dependsOn(":app:run")
}

tasks.register("createDistributable") {
    group = "compose desktop"
    description = "Creates native distributable bundle"
    dependsOn(":app:createDistributable")
}

tasks.register("package") {
    group = "compose desktop"
    description = "Packages the Compose Desktop application"
    dependsOn(":app:package")
}
