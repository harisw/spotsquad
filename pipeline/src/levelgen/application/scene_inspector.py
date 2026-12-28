"""Inspecting a scene: twice at the whole picture, then up close where the two disagree."""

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


class SceneInspector:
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

    def detect_all(self, labels: Sequence[str]) -> list[list[Detection]]:
        """Ask for every object, DETECTION_PASSES times. Returns what each pass saw."""
        passes: list[list[Detection]] = []
        for pass_number in range(1, DETECTION_PASSES + 1):
            passes.append(self._detect_cached("detect", str(pass_number), self._scene_png, labels))
        return passes

    def recheck_disputed(
        self, passes: list[list[Detection]], disputed: list[ObjectSpec]
    ) -> list[list[Detection]]:
        """The same passes, with new boxes for the disputed objects, as far as MAX_ZOOMS allows.

        Each pass zooms in on the place it saw itself, so the two still have to agree: if they
        were looking at different things, they keep disagreeing.
        """
        zoomed = disputed[: MAX_ZOOMS // len(passes)]
        rechecked: list[list[Detection]] = []
        for pass_number, detections in enumerate(passes, start=1):
            rechecked.append(self._recheck_pass(detections, zoomed, pass_number))
        return rechecked

    def _recheck_pass(
        self, detections: list[Detection], zoomed: list[ObjectSpec], pass_number: int
    ) -> list[Detection]:
        spec_by_label = {label_key(spec.label): spec for spec in zoomed}
        result: list[Detection] = []
        for detection in detections:
            spec = spec_by_label.get(detection.label)
            if spec is None:
                result.append(detection)
            else:
                result.extend(self._detect_in_close_up(spec, detection.box, pass_number))
        return result

    def _detect_in_close_up(self, spec: ObjectSpec, box: Box, pass_number: int) -> list[Detection]:
        frame = box.surroundings(self.scene.width, self.scene.height)
        close_up_png = self._crop_close_up(frame)
        name = f"{spec.slug}-{pass_number}"
        found: list[Detection] = []
        for detection in self._detect_cached("zoom", name, close_up_png, [spec.label]):
            if detection.label == label_key(spec.label):
                found.append(Detection(detection.label, detection.box.placed_in(frame)))
        return found

    def _crop_close_up(self, frame: Box) -> bytes:
        width, height = self.scene.size
        corners = (
            round(frame.left * width),
            round(frame.top * height),
            round(frame.right * width),
            round(frame.bottom * height),
        )
        close_up = self.scene.crop(corners).resize((ZOOM_PIXELS, ZOOM_PIXELS))
        buffer = io.BytesIO()
        close_up.save(buffer, format="PNG")
        return buffer.getvalue()

    def _detect_cached(
        self, step: str, name: str, png: bytes, labels: Sequence[str]
    ) -> list[Detection]:
        """Ask the detector, unless the answer is on disk. The adapter writes the prompt."""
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
