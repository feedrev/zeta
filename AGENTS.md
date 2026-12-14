# Zeta — Development Guidelines

## Project context

Zeta is a development tool for managing REST/SOAP mock scenarios using WireMock 3.13.2.

- Backend: Java 11.
- Mock server: WireMock 3.13.2 standalone, running in Docker.
- Backend integration: WireMock extension registered through ServiceLoader.
- Frontend: React.
- Administrative functionality is exposed through the Zeta HTTP API.
- Scenarios and native WireMock mappings are stored in a filesystem workspace.

Preserve existing WireMock behavior, native mapping compatibility, scenario lifecycle rules, and HTTP API contracts unless the task explicitly requires changes.

Do not introduce architectural changes outside the scope of the current task.

## Design principles

The primary goal is **code that is easy to understand, modify, and maintain**.

Follow these principles:

1. **One responsibility per class.** A class should have a clear purpose and a cohesive set of methods.
2. **One decision in one place.** Avoid duplicating business rules, validation logic, and configuration.
3. **Prefer simple composition.** Use small collaborating classes when responsibilities are genuinely different.
4. **Avoid speculative abstractions.** Do not introduce interfaces, factories, inheritance hierarchies, or frameworks without a concrete need.
5. **Prefer explicit behavior.** Use meaningful names, straightforward control flow, and clear contracts.
6. **Keep methods focused.** Extract a method when it makes the intent clearer or separates an independent operation.
7. **Avoid unnecessary mutable state.** Prefer local variables and immutable values where practical.
8. **Keep dependencies understandable.** A class should depend only on what it needs.
9. **Preserve behavioral consistency.** Similar operations should follow consistent rules and error-handling conventions.

Do not optimize for the smallest number of classes or lines of code. A few small, understandable classes are preferable to one large class with unrelated responsibilities.

At the same time, do not split code merely to reduce line counts.

## Before changing code

Read the relevant implementation and understand how the requested behavior fits into the existing design.

Before adding significant functionality to an existing class, consider whether it belongs to that class's responsibility.

If the change introduces a distinct responsibility, prefer extracting it into a separate component **before the existing class becomes overloaded**.

Reuse existing mechanisms when they are suitable.

Do not create alternative implementations of functionality already provided by the project or WireMock without a demonstrated reason.

If a design decision is unclear or has meaningful trade-offs, explain the options briefly before implementing a substantial change.

## Working process

Work in small, reviewable steps.

- Implement only the agreed scope.
- Avoid unrelated cleanup and refactoring.
- Do not rewrite existing classes when a targeted change is sufficient.
- Do not make speculative improvements for future requirements.
- Do not introduce new dependencies without explaining their necessity.
- Do not silently change public contracts or established behavior.
- Do not implement subsequent steps unless requested.

Refactor when necessary to keep the current change understandable, but avoid broad architectural refactoring.

When a task is explicitly research-only, do not modify production code.

## Java-specific guidelines

- Maintain compatibility with Java 11.
- Follow the existing package structure and naming conventions.
- Prefer ordinary Java classes and standard library capabilities.
- Avoid nested classes when a separate named class would express an independent responsibility more clearly.
- Avoid unnecessary interfaces with only one implementation.
- Keep error handling explicit and consistent with existing project conventions.
- Do not silently swallow failures or return misleading success results.
- Respect the existing WireMock extension lifecycle and API.

## Safety and compatibility

Zeta manages filesystem resources and runtime WireMock state.

Changes must respect existing workspace boundaries, path validation, scenario lifecycle rules, and consistency requirements.

Do not introduce operations that may unexpectedly remove mappings, reset WireMock, or change the active scenario.

Treat incoming service data as untrusted. Do not expose sensitive request data through newly introduced logs or diagnostics.

Do not change Docker configuration, deployment behavior, or HTTP contracts unless explicitly required.

## Verification

Follow the verification scope of the current task.

If test changes or execution are intentionally deferred, respect that decision. Do not modify or run tests outside the agreed scope.

Never claim that a build or test passed unless it was actually executed.

Report relevant limitations or unverified behavior.

## Git operations

Do not commit, push, rebase, reset, or perform destructive Git operations without explicit permission.

Do not discard existing user changes.

## Refactoring

Use the `$refactoring` skill for code quality audits, dedicated
refactoring tasks, and continuation of ongoing refactoring work.

During regular development, use the skill when a concrete code
quality problem obstructs the current task or when preparatory
refactoring would materially simplify the requested change.

Do not expand the task with unrelated improvements or perform
refactoring solely for stylistic consistency.

For long-running refactoring, maintain `REFACTORING.md` according
to the skill instructions.

Follow existing project constraints. The skill does not override
project-specific instructions or previously agreed decisions.
