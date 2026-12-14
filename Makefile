.PHONY: build dev-up dev-down demo-up demo-down test help

help:
	@echo "Доступные команды:"
	@echo "  make dev-up           Запустить разработку: http://127.0.0.1:15173/__zeta/"
	@echo "  make dev-down         Остановить окружение разработки"
	@echo "  make demo-up          Запустить демо: http://127.0.0.1:18080/__zeta/"
	@echo "  make demo-down        Остановить демо"
	@echo "  make build [OUT=dir]  Собрать JAR в backend/extension/target/ и дополнительно в OUT"
	@echo "  make test             Выполнить тесты"
	@echo "  make help             Показать доступные команды"

build:
	@if [ -n "$(OUT)" ]; then \
		./build.sh "$(OUT)"; \
	else \
		./build.sh; \
	fi

# Keep the same relative-path base for Compose and delegated Bake builds.
dev-up:
	bash docker/init-catalog.sh local-dev
	cd docker && docker compose -p zeta-dev \
		-f compose.yml \
		-f compose.dev.yml \
		up -d --build

dev-down:
	cd docker && docker compose -p zeta-dev \
		-f compose.yml \
		-f compose.dev.yml \
		down

demo-up:
	bash docker/init-catalog.sh local-demo
	cd docker && docker compose -p zeta-standalone \
		-f compose.yml \
		-f compose.demo.yml \
		up -d --build

demo-down:
	cd docker && docker compose -p zeta-standalone \
		-f compose.yml \
		-f compose.demo.yml \
		down

test:
	docker build --no-cache \
		-f docker/Dockerfile \
		--build-arg SKIP_TESTS=false --target backend-dev \
		.
	cd docker && docker compose -p zeta-test \
		-f compose.yml \
		-f compose.dev.yml \
		run --rm --no-deps vite sh -c "npm ci && npm test"
