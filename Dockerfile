# Start with a base image that has Java (using Eclipse Temurin for JDK 21)
FROM eclipse-temurin:21-jre

# Set the working directory
WORKDIR /app

# Copy the application's JAR and dependencies
COPY target/ty-multiverse-backend.jar /app/ty-multiverse-backend.jar

# Set the working directory
WORKDIR /app

# Expose the application's port
EXPOSE 8080

# Set the environment variable for Spring profile
ENV SPRING_PROFILES_ACTIVE=platform

# Set JVM memory options
ENV JAVA_OPTS="-Xms256m -Xmx640m -XX:+UseG1GC -XX:MaxGCPauseMillis=200 -XX:+UseStringDeduplication"

# Run as the base image's non-root user (uid 1000); k8s also enforces runAsNonRoot
USER 1000:1000

# Run the application with the specified profile and JVM options
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/ty-multiverse-backend.jar --spring.profiles.active=${SPRING_PROFILES_ACTIVE}"]
