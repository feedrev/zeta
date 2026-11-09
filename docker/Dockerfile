FROM node:22.23.3-bookworm-slim AS frontend
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM maven:3.9.9-eclipse-temurin-17 AS backend
WORKDIR /build/backend/extension
COPY backend/extension/ ./
COPY --from=frontend /build/frontend/dist/ /build/frontend/dist/
RUN mvn -B -ntp clean package

FROM scratch AS artifact
COPY --from=backend /build/backend/extension/target/zeta-wiremock-extension.jar /zeta-wiremock-extension.jar

FROM maven:3.9.9-eclipse-temurin-17 AS backend-dev
WORKDIR /build/backend/extension
COPY backend/extension/ ./
RUN mvn -B -ntp -Denforcer.skip=true clean package

FROM wiremock/wiremock:3.13.2 AS runtime-dev
COPY --from=backend-dev /build/backend/extension/target/zeta-wiremock-extension.jar /var/wiremock/extensions/zeta-wiremock-extension.jar

FROM wiremock/wiremock:3.13.2 AS runtime
COPY --from=backend /build/backend/extension/target/zeta-wiremock-extension.jar /var/wiremock/extensions/zeta-wiremock-extension.jar
