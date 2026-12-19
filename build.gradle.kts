plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
}

group = "com.japicraft"
version = "INDEV"

repositories {
    mavenCentral()
}

dependencies {
    // core
    implementation("net.minestom:minestom:2026.12.17a-26.4.1")
    // logging
    implementation("org.slf4j:slf4j-simple:2.0.20")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

val pack = tasks.register<Zip>("resourcePack") {
    description = "Builds and packages the server resource pack."
    from("pack.mcmeta")
    from("assets") {
        into("assets")
    }
    archiveFileName.set("pack.zip")
}

tasks {
    test {
        useJUnitPlatform()
    }
    jar {
        manifest {
            attributes["Main-Class"] = "com.japicraft.League"
        }
    }
    build {
        dependsOn(shadowJar)
    }
    shadowJar {
        filesMatching(listOf("META-INF/services/**", "META-INF/*.kotlin_module")) {
            duplicatesStrategy = DuplicatesStrategy.INCLUDE
        }
        archiveClassifier.set("")
        archiveVersion.set("")
        archiveBaseName.set("league")
        mergeServiceFiles()
    }
    processResources {
        from(pack.flatMap {
            it.archiveFile
        })
    }
}
