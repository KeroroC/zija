import unittest
import wave
from io import BytesIO

from server import decode, RATE


def recording(seconds):
    data = BytesIO()
    with wave.open(data, "wb") as audio:
        audio.setnchannels(1)
        audio.setsampwidth(2)
        audio.setframerate(8000)
        audio.writeframes(bytes(16000 * seconds))
    return data.getvalue()


class AudioTest(unittest.TestCase):
    def test_resamples_in_memory(self):
        samples = decode(recording(1))
        self.assertAlmostEqual(len(samples), RATE, delta=64)
        self.assertFalse(samples.any())

    def test_limits_decoded_duration(self):
        with self.assertRaisesRegex(ValueError, "too long"):
            decode(recording(61))


if __name__ == "__main__":
    unittest.main()
