FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY . .
RUN ./gradlew :app:installDist --no-daemon

FROM eclipse-temurin:21-jre
WORKDIR /opt/app
COPY --from=build /src/app/build/install/ai-agent /opt/app
EXPOSE 8080
ENV PORT=8080
ENV OLLAMA_BASE_URL=http://ollama:11434
ENV OLLAMA_MODEL=llama3.2
ENTRYPOINT ["/opt/app/bin/ai-agent"]
