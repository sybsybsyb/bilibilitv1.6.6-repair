#!/bin/bash
set -euo pipefail
#d2j-dex2jar --force ../../bv0/build/apk/classes.dex
find classes -name '*.class' -delete
javac -Xdiags:verbose -classpath 'lib/*:exo/*' $(find classes -name *.java)
find classes/com/bilibili/tv -name 'R$*.class' -delete
rm -f classes/com/bilibili/tv/R.class classes/bl/u.class
java -jar dx.jar --dex --output=out.dex classes
java -jar baksmali-2.5.2.jar d out.dex -l -o ../smali
