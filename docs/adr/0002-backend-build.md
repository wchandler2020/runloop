# ADR 0002: Backend build tool and project setup

Date: 2026-12-03
Status: Accepted

## Context
Generating the Spring Boot backend skeleton. Needed to choose a build
tool, Spring Boot version and base package.

## Decision
- Maven with the Maven wrapper (mvnw)
- Spring Boot 4.2.0 (latest stable; skipped 4.2.1-SNAPSHOT)
- Java 25, set as my Mac's default via JAVA_HOME
- Base package: com.runloop
- Started with only Web + Actuator; database dependencies come in step 1.2

## Alternatives considered
- Gradle: rejected. I already know Maven, so I can explain the whole
  build, and Maven is common in enterprise Java.
- Adding JPA/Flyway now: deferred. Without DB config the app would fail
  to start; adding them in their own step keeps every step runnable.

## Consequences
- Anyone can build with ./mvnw, no Maven install needed.
- /actuator/health gives a simple "is it alive" check from day one.
