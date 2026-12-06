.PHONY: test run ui docker-build docker-run docker-ui clean

test:
	mvn test

run:
	mvn test-compile exec:java -Dexec.mainClass="com.yubi.pricing.Main"

ui:
	mvn test-compile exec:java -Dexec.mainClass="com.yubi.pricing.Main" -Dexec.args="--serve"

docker-build:
	docker build -t yubi-bond-pricer .

docker-run: docker-build
	docker run --rm yubi-bond-pricer

docker-ui: docker-build
	docker run --rm -p 8080:8080 yubi-bond-pricer --serve

clean:
	mvn clean
