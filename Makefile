.PHONY: docs-check verify-m0 web-install web-build gradle-build clean

docs-check:
	python3 tools/check_docs.py

verify-m0: docs-check
	bash tools/verify_m0.sh

web-install:
	pnpm install

web-build:
	pnpm --filter @quantlink-fin/web build

gradle-build:
	./gradlew build

clean:
	rm -rf web/dist tests/visual/diffs tests/visual/report
