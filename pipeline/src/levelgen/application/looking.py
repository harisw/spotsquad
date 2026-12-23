"""Looking at a scene: twice at the whole picture, then up close where the two disagree."""

import io
from collections.abc import Sequence
from functools import partial

from PIL import Image

from levelgen.application.ports import Detector
from levelgen.application.steps import STEP_VERSION, StepStore, fingerprint
from levelgen.contract import Step, sha256_of
from levelgen.domain.detection import Detection, DetectionParseError, parse_detections
from levelgen.domain.geometry import Box
from levelgen.domain.theme import ObjectSpec, label_key
from levelgen.log import log

DETECTION_PASSES = 2
MAX_ZOOMS = 10  # per picture: zooming costs time and quota, and a few more answers are enough
ZOOM_PIXELS = 896  # a close-up is enlarged to this, so a small object has pixels to look at


class SceneLook:
    """One picture and everything the detector is asked about it. `steps` records each question."""

    def __init__(
        self,
        store: StepStore,
        detector: Detector,
        scene_png: bytes,
        attempt: int,
    ) -> None:
        self._store = store
        self._detector = detector
        self._scene_png = scene_png
        self.scene = Image.open(io.BytesIO(scene_png))
        self.scene.load()
        self._attempt = attempt
        self.steps: list[Step] = []

    def whole(self, labels: Sequence[str]) -> list[list[Detection]]:
        """Ask for every object, DETECTION_PASSES times. Returns what each pass saw."""
        passes: list[list[Detection]] = []
        for number in range(1, DETECTION_PASSES + 1):
            passes.append(self._ask("detect", str(number), self._scene_png, labels))
        return passes

    def closer(
        self, passes: list[list[Detection]], disputed: list[ObjectSpec]
    ) -> list[list[Detection]]:
        """The same passes, with new boxes for the disputed objects, as far as MAX_ZOOMS allows.

        Each pass zooms in on the place it saw itself, so the two still have to agree: if they
        were looking at different things, they keep disagreeing.
        """
        zoomed = disputed[: MAX_ZOOMS // len(passes)]
        labels = {label_key(spec.label) for spec in zoomed}
        result: list[list[Detection]] = []
        for number, detections in enumerate(passes, start=1):
            kept = [d for d in detections if d.label not in labels]
            for spec in zoomed:
                for detection in detections:
                    if detection.label == label_key(spec.label):
                        kept.extend(self._zoom(spec, detection.box, number))
            result.append(kept)
        return result

    def _zoom(self, spec: ObjectSpec, box: Box, pass_number: int) -> list[Detection]:
        width, height = self.scene.size
        frame = box.surroundings(width, height)
        corners = (
            round(frame.left * width),
            round(frame.top * height),
            round(frame.right * width),
            round(frame.bottom * height),
        )
        close_up = self.scene.crop(corners).resize((ZOOM_PIXELS, ZOOM_PIXELS))
        buffer = io.BytesIO()
        close_up.save(buffer, format="PNG")
        found: list[Detection] = []
        for d in self._ask("zoom", f"{spec.slug}-{pass_number}", buffer.getvalue(), [spec.label]):
            if d.label == label_key(spec.label):
                found.append(Detection(d.label, d.box.placed_in(frame)))
        return found

    def _ask(self, step: str, name: str, png: bytes, labels: Sequence[str]) -> list[Detection]:
        text, record = self._store.run(
            f"a{self._attempt}-{step}-{name}.txt",
            key=fingerprint(
                step=step, version=STEP_VERSION, labels="\n".join(labels), scene=sha256_of(png)
            ),
            attempt=self._attempt,
            call=partial(self._detector.detect, png, labels),
        )
        self.steps.append(record.as_step())
        if record.box_format is None:
            raise ValueError(f"{record.model} didn't say how it writes a box")
        try:
            return parse_detections(text.decode("utf-8"), record.box_format)
        except DetectionParseError as error:
            # Counts as "saw nothing": without enough answers, the next attempt redraws.
            log.warning("detect.unreadable", step=record.name, error=str(error))
            return []
