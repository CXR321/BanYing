import unittest
from worker import classify

class ClassificationTest(unittest.TestCase):
 def choose(self,worst=3,risk=60,reason='priority',face=0,person=0):
  return classify(dict(reason=reason,worst=worst,risk=risk),
    dict(face=[[[0,0,0,0,face]]],person=[[[0,0,0,0,person]]]))
 def test_clear_pan(self):
  self.assertEqual(self.choose(worst=2.75,face=.169,person=.47),'scenery')
 def test_weak_detection_not_scenery(self):
  self.assertEqual(self.choose(worst=.13,person=.172),'people')
  self.assertEqual(self.choose(face=.2),'people')
  self.assertEqual(self.choose(reason='foreground'),'people')
 def test_ambiguous(self):
  self.assertIsNone(self.choose(worst=.5))
  self.assertIsNone(self.choose(reason='creature'))
  self.assertIsNone(self.choose(risk=34,reason='foreground'))

if __name__=='__main__':unittest.main()
