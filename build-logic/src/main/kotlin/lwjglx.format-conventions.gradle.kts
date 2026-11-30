plugins {
    id("com.diffplug.spotless")
    id("dev.openjavaformat.java-format")
}

spotless {
    format("misc") {
        target(
            "**/*.md",
            "**/*.toml",
            "**/.editorconfig",
            "**/.gitattributes",
            "**/.gitignore",
            "gradle.properties",
        )
        trimTrailingWhitespace()
        endWithNewline()
    }
}
