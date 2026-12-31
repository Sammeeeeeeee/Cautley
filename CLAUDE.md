# Testing

- While working, run only the test classes of what you changed: `./gradlew :app:testDebugUnitTest --tests '*SuggestTest'`. The pull request runs all of them.
- The full emulator check (`start.yml`, by hand, with `everything`) is only for changes to what it covers.
