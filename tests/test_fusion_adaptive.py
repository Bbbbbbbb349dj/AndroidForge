"""Compile and execute the actual pure Kotlin governor; static wiring checks only for Android."""
import pathlib, subprocess, tempfile, shutil, unittest
ROOT=pathlib.Path(__file__).resolve().parents[1]
P=ROOT/'composeApp/src/commonMain/kotlin/com/nuvio/app/features/player'
HARNESS='''package com.nuvio.app.features.player
fun main() {
 var n=0
 fun verify(ok:Boolean) { check(ok); n++ }
 val g=CinemaAdaptivePolicy()
 verify(g.sample(0,true,false,false).tier==2)
 verify(g.sample(3,true,false,false).tier==2)
 verify(g.sample(6,true,false,false).tier==1)
 verify(g.sample(9,true,false,false).tier==1)
 verify(g.sample(12,true,false,false).tier==0)
 repeat(12) { g.sample(12,true,false,false) }
 verify(g.sample(12,true,false,false).tier==1)
 repeat(12) { g.sample(12,true,false,false) }
 verify(g.sample(12,true,false,false).tier==2)
 verify(g.sample(12,true,false,true).tier==0)
 repeat(30) { verify(g.sample(12,true,false,true).tier==0) }
 g.reset()
 repeat(15) { verify(g.sample(null,false,true,false).waitSeconds in 1..5) }
 verify(g.sample(null,false,true,false).waitSeconds==5)
 repeat(80) { g.sample(null,true,false,false) }
 verify(g.sample(null,true,false,false).waitSeconds==1)
 g.reset()
 verify(g.sample(100,true,false,false).tier==2)
 verify(g.sample(0,true,false,false).tier==2)
 verify(g.sample(100,false,false,false).tier==2)
 verify(CinemaAdaptivePolicy.rendererOptions(0)["deband"]=="no")
 verify(CinemaAdaptivePolicy.rendererOptions(2)["scale"]=="spline36")
 println("PASS: $n adaptive policy assertions")
}
'''
class TestAdaptive(unittest.TestCase):
 def test_policy(self):
  if not shutil.which('kotlinc') or not shutil.which('java'):
   self.skipTest('Local kotlinc and Java required')
  with tempfile.TemporaryDirectory() as tmp:
   t=pathlib.Path(tmp); (t/'Main.kt').write_text(HARNESS)
   r=subprocess.run([shutil.which('kotlinc'),str(P/'CinemaAdaptivePolicy.kt'),str(t/'Main.kt'),'-include-runtime','-d',str(t/'test.jar')],capture_output=True,text=True); self.assertEqual(r.returncode,0,r.stderr)
   r=subprocess.run(['java','-jar',str(t/'test.jar')],capture_output=True,text=True); print(r.stdout); self.assertEqual(r.returncode,0,r.stderr)
 def test_wiring(self):
  a=ROOT/'composeApp/src/androidMain/kotlin/com/nuvio/app/features'
  self.assertIn('adaptCinemaNow(', (a/'player/PlayerEngine.android.kt').read_text())
  self.assertIn('hasNativeDecoder(format.sampleMimeType)',(a/'player/swdecoder/SoftwareVideoRenderer.kt').read_text())
  self.assertIn('METHOD(nativeHasDecoder)',(ROOT/'androidApp/src/main/cpp/sw_video.c').read_text())
  h=(a/'downloads/AndroidDownloadTransfer.kt').read_text(); self.assertIn('batch.zip(fetched)',h); self.assertIn('output.sync()',h)
  self.assertIn('remuxLocalContainerForRecovery(failedSource)',(P/'PlayerScreenRuntimeUi.kt').read_text())
if __name__=='__main__': unittest.main(verbosity=2)
