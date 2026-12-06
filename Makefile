.PHONY: test run docker-build docker-run clean

test:
	mvn test

run:
	mvn test-compile exec:java -Dexec.mainClass="com.yubi.pricing.Main"

docker-build:
	docker build -t yubi-bond-pricer .

docker-run: docker-build
	docker run --rm yubi-bond-pricer

clean:
	mvn clean
