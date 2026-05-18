#!/usr/bin/env sh
# -----------------------------------------------------------------------------
# Gradle start up script for UN*X
#
# The environment variables JVM_OPTS, GRADLE_OPTS and GRADLE_USER_HOME can be used to
# modify the JVM options, the Gradle options and Gradle user home respectively.
# -----------------------------------------------------------------------------

# Add default JVM options here. You can also use JAVA_OPTS and GRADLE_OPTS to pass JVM options to this script.
DEFAULT_JVM_OPTS="-Xmx1536m"

APP_NAME="Gradle"

# Determine the location of the Gradle distribution.
# Used for setting the default value of GRADLE_USER_HOME.
progname=$0

# use the directory of this script as the base directory.
dirname="`dirname "$progname"`"
cd "$dirname"

# Determine JAVA_HOME if not set.
if [ -z "$JAVA_HOME" ] ; then
  if [ -x "/usr/bin/java" ] ; then
    JAVA_HOME="/usr"
  fi
fi

EXECUTABLE="java"
if [ -n "$JAVA_HOME" ] ; then
  if [ -x "$JAVA_HOME/bin/java" ] ; then
    EXECUTABLE="$JAVA_HOME/bin/java"
  fi
fi

if [ ! -x "$EXECUTABLE" ] ; then
  echo "ERROR: JAVA_HOME is not set and no 'java' command could be found in your PATH." 1>&2
  exit 1
fi

# Setup Gradle home and initiate wrapper.
DEFAULT_JVM_OPTS="$DEFAULT_JVM_OPTS"
CLASSPATH="./gradle/wrapper/gradle-wrapper.jar"

exec "$EXECUTABLE" $DEFAULT_JVM_OPTS -classpath "$CLASSPATH" org.gradle.wrapper.GradleWrapperMain "$@"
