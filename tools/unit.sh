#!/bin/bash
# Runs the filter engine and address tests on the PC. Optional arguments: real filter lists.
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Android/Android Studio/jbr}"
K="/c/Program Files/Android/Android Studio/plugins/Kotlin/kotlinc/lib"
AJ="${LOCALAPPDATA//\\//}/Android/Sdk/platforms/android-36/android.jar"
S=app/src/main/java/com/rota/browser
O="$(mktemp -d)"
printf 'package com.rota.browser\nobject App { var isPrivateProcess = false }\n' > "$O/AppStub.kt"
"$JAVA_HOME/bin/java" -Xmx1g -cp "$(cygpath -w "$K/kotlin-compiler.jar")" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -kotlin-home "$(cygpath -w "$K/..")" -cp "$AJ" -d "$(cygpath -w "$O/t.jar")" \
  $S/Filters.kt $S/Urls.kt $S/CardRules.kt $S/Prefs.kt $S/Tr.kt "$(cygpath -w "$O/AppStub.kt")" tools/FiltersTest.kt || exit 1
"$JAVA_HOME/bin/java" -cp "$(cygpath -w "$O/t.jar");$(cygpath -w "$K/kotlin-stdlib.jar");$AJ" FiltersTestKt "$@"
R1=$?
# The rest of the app's own logic, on the classes of the last debug build; files are exchanged with the desktop's code.
[ -f build/debug/kt.jar ] || { echo "no build/debug/kt.jar: run tools/apk.sh debug first"; exit 1; }
X="$(cygpath -m "$O")"
node -e "require('fs').writeFileSync('$X/pc.rota',require('../src/main/backup.js').encrypt({notes:[{text:'bilgisayar'}]},'Çok-gizli parola 1'))"
"$JAVA_HOME/bin/java" -Xmx1g -cp "$(cygpath -w "$K/kotlin-compiler.jar")" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -jvm-target 17 -kotlin-home "$(cygpath -w "$K/..")" -cp "$AJ;build/debug/kt.jar" -d "$X/a.jar" tools/AppTest.kt || exit 1
"$JAVA_HOME/bin/java" -cp "$X/a.jar;build/debug/kt.jar;build/debug/java.jar;$(cygpath -w "$K/kotlin-stdlib.jar");$AJ" AppTestKt "$X"; R2=$?
node -e "
const fs=require('fs'),{decrypt}=require('../src/main/backup.js'),{decode}=require('../src/main/qrdecode.js');let bad=0;
if(decrypt(fs.readFileSync('$X/telefon.rota'),'Çok-gizli parola 1').notes[0].text!=='şifreli ığüö'){bad++;console.log('FAIL desktop opens phone backup')}
for(const l of fs.readFileSync('$X/qr.txt','utf8').split('\n')){const [t,m]=l.split('\t'),g=m.split('/'),s=6,q=4,n=(g.length+2*q)*s,d=new Uint8ClampedArray(n*n*4).fill(255);
 for(let y=0;y<n;y++)for(let x=0;x<n;x++){const r=g[Math.floor(y/s)-q],c=r&&r[Math.floor(x/s)-q];if(c==='1'){const i=(y*n+x)*4;d[i]=d[i+1]=d[i+2]=0}}
 let got=null;try{got=decode(d,n,n)}catch(e){got=String(e)} if(got!==t){bad++;console.log('FAIL qr',t.length,got&&String(got).slice(0,60))}}
console.log('desktop reads phone files:',bad?'FAILED':'ok');process.exit(bad?1:0)"; R3=$?
"$JAVA_HOME/bin/java" -Xmx1g -cp "$(cygpath -w "$K/kotlin-compiler.jar")" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -no-reflect -jvm-target 17 -kotlin-home "$(cygpath -w "$K/..")" -d "$X/w.jar" $S/Wg.kt tools/WgTest.kt || exit 1
"$JAVA_HOME/bin/java" -cp "$X/w.jar;$(cygpath -w "$K/kotlin-stdlib.jar")" WgTestKt; R4=$?
exit $((R1+R2+R3+R4))
