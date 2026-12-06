# Convenience targets (POSIX make). Windows users: scripts/*.ps1 do the same.
.PHONY: run evaluate test bench docker docker-run docker-evaluate clean

run:            ## build UI + jar, serve on :8080
	./scripts/run.sh serve

evaluate:       ## one-shot evaluation on bundled sample data
	./scripts/run.sh evaluate

test:           ## Vitest + JUnit suites
	./scripts/test.sh

bench:          ## benchmark harness -> benchmarks/results/
	./scripts/benchmark.sh

docker:
	docker build -t bondx .

docker-run: docker
	docker run --rm -p 8080:8080 bondx

docker-evaluate: docker
	docker run --rm bondx --bondx.mode=evaluate

clean:
	./mvnw -q clean
	rm -rf out src/frontend/dist
