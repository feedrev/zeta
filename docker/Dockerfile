FROM node:22.23.3-bookworm-slim AS frontend
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM maven:3.9.9-eclipse-temurin-17 AS backend-source
WORKDIR /build/backend
COPY backend/pom.xml ./
COPY backend/catalog/ ./catalog/
COPY backend/extension/ ./extension/
ARG SKIP_TESTS=false

FROM backend-source AS backend
COPY --from=frontend /build/frontend/dist/ /build/frontend/dist/
RUN mvn -B -ntp -DskipTests="$SKIP_TESTS" clean package

FROM scratch AS artifact
COPY --from=backend /build/backend/extension/target/zeta-wiremock-extension.jar /zeta-wiremock-extension.jar

FROM backend-source AS backend-dev
RUN mvn -B -ntp -DskipTests="$SKIP_TESTS" -Denforcer.skip=true clean package

FROM backend-source AS backend-catalog
# Package exactly one ServiceLoader factory in the Catalog image.
RUN printf '%s\n' local.zeta.wiremock.ZetaCatalogExtensionFactory \
      > extension/src/main/resources/META-INF/services/com.github.tomakehurst.wiremock.extension.ExtensionFactory \
    && mvn -B -ntp -Dmaven.test.skip=true -Denforcer.skip=true clean package

FROM wiremock/wiremock:3.13.2 AS runtime-catalog
COPY --from=backend-catalog /build/backend/extension/target/zeta-wiremock-extension.jar /var/wiremock/extensions/zeta-wiremock-extension.jar

FROM wiremock/wiremock:3.13.2 AS runtime-dev
COPY --from=backend-dev /build/backend/extension/target/zeta-wiremock-extension.jar /var/wiremock/extensions/zeta-wiremock-extension.jar

FROM wiremock/wiremock:3.13.2 AS runtime
COPY --from=backend /build/backend/extension/target/zeta-wiremock-extension.jar /var/wiremock/extensions/zeta-wiremock-extension.jar
