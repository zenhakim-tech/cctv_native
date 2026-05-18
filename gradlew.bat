@echo off
setlocal
set DIRNAME=%~dp0
set JAVA_EXE=%JAVA_HOME%\bin\java.exe
if not exist "%JAVA_EXE%" set JAVA_EXE=java
if not exist "%JAVA_EXE%" goto noJava
set CLASSPATH=%DIRNAME%gradle\wrapper\gradle-wrapper.jar
"%JAVA_EXE%" -classpath "%CLASSPATH%" org.gradle.wrapper.GradleWrapperMain %*
exit /b %ERRORLEVEL%
:noJava
echo ERROR: JAVA_HOME is not set and no 'java' command could be found in your PATH.
exit /b 1
