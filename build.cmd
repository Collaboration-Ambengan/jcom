@echo off
rem Build jcom jars into build\ (see build.sh). Needs a JDK 22+ (javac and jar on PATH,
rem or JAVA_HOME set) and tar.exe (built into Windows 10/11).
setlocal enabledelayedexpansion
set "HERE=%~dp0"
set "HERE=%HERE:~0,-1%"
for %%I in ("%HERE%\..") do set "SRC=%%~fI"
set /p VER=<"%HERE%\VERSION"
set "BIN="
if defined JAVA_HOME set "BIN=%JAVA_HOME%\bin\"
set "OUT=%HERE%\build"
if exist "%OUT%" rmdir /s /q "%OUT%"
mkdir "%OUT%\classes" "%OUT%\test-classes"
cd /d "%SRC%"
dir /s /b jcom\*.java | findstr /v /i "\\jcom\\test\\ \\jcom\\build\\" > "%OUT%\main.txt"
"%BIN%javac" --release 22 -nowarn -d "%OUT%\classes" @"%OUT%\main.txt" || exit /b 1
"%BIN%javac" --release 22 -nowarn -cp "%OUT%\classes" -d "%OUT%\test-classes" jcom\test\*.java || exit /b 1
copy /y "%HERE%\LICENSE_APACHEv2.txt" "%OUT%\classes\" >nul
"%BIN%jar" --create --file "%OUT%\jcom-%VER%.jar" --main-class jcom.WinMDDump -C "%OUT%\classes" . || exit /b 1
"%BIN%jar" --create --file "%OUT%\jcom-%VER%-tests.jar" -C "%OUT%\test-classes" . || exit /b 1
"%BIN%jar" --create --file "%OUT%\jcom-%VER%-sources.jar" jcom\LICENSE_APACHEv2.txt jcom\com jcom\ecma335 jcom\winmd jcom\winrt jcom\WinMDDump.java || exit /b 1
echo Built:
dir /b "%OUT%\*.jar"
