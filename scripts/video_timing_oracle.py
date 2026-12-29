"""Independent integer reference for M0/B08 video timing; not an Android encoder."""
from bisect import bisect_right
import argparse
import csv
from dataclasses import dataclass
from pathlib import Path

MICROS = 1_000_000
MAX_FRAMES = 1_000_000


def integer(name, value, minimum=0):
    if type(value) is not int or value < minimum:
        raise ValueError(f"{name} must be an integer >= {minimum}")


@dataclass(frozen=True)
class Rate:
    numerator: int
    denominator: int = 1

    def __post_init__(self):
        integer("numerator", self.numerator, 1)
        integer("denominator", self.denominator, 1)
        if self.numerator > MICROS * self.denominator:
            raise ValueError("rate exceeds microsecond timestamp resolution")

    def pts(self, index):
        integer("frame index", index)
        return index * MICROS * self.denominator // self.numerator

    def count(self, duration_us):
        integer("duration", duration_us)
        divisor = MICROS * self.denominator
        return (duration_us * self.numerator + divisor - 1) // divisor


@dataclass(frozen=True)
class Frame:
    frame_id: int
    pts_us: int
    source_pts_us: int


def expected_frames(rate, source_pts, trim_start_us, trim_end_us):
    """Unity-speed hold-last policy; include predecessor before trim start if needed."""
    integer("trim start", trim_start_us)
    integer("trim end", trim_end_us)
    if trim_end_us <= trim_start_us:
        raise ValueError("trim must be nonempty")
    samples = tuple(source_pts)
    for sample in samples:
        integer("source PTS", sample)
    if not samples or any(a >= b for a, b in zip(samples, samples[1:])):
        raise ValueError("source presentation timestamps must be strictly increasing")
    if samples[0] > trim_start_us:
        raise ValueError("missing decoded predecessor at trim start")
    count = rate.count(trim_end_us - trim_start_us)
    if count > MAX_FRAMES:
        raise ValueError("fixture exceeds maximum frame count")
    for index in range(count):
        pts = rate.pts(index)
        source = samples[bisect_right(samples, trim_start_us + pts) - 1]
        yield Frame(index, pts, source)


def verify_frames(expected, observed, offset_us=0, tolerance_us=0):
    """Verify presentation-ordered decoded frame identities and timestamps.

    Caller supplies explicit container start offset; never infer it from bad data.
    Source identity may repeat for VFR holds; output frame identity may not.
    """
    integer("offset", offset_us)
    integer("tolerance", tolerance_us)
    if tolerance_us > 1000:
        raise ValueError("tolerance exceeds oracle limit of 1000 microseconds")
    expected, observed = list(expected), list(observed)
    if len(expected) != len(observed):
        raise ValueError(f"frame count: expected {len(expected)}, observed {len(observed)}")
    previous = -1
    for want, got in zip(expected, observed):
        for name, value in vars(got).items():
            integer(name, value)
        actual_pts = got.pts_us - offset_us
        if actual_pts < 0 or actual_pts <= previous:
            raise ValueError(f"frame {want.frame_id}: nonmonotonic presentation timestamp")
        if got.frame_id != want.frame_id:
            raise ValueError(f"frame {want.frame_id}: wrong decoded frame identity {got.frame_id}")
        if abs(actual_pts - want.pts_us) > tolerance_us:
            raise ValueError(f"frame {want.frame_id}: presentation timestamp mismatch")
        if got.source_pts_us != want.source_pts_us:
            raise ValueError(f"frame {want.frame_id}: wrong source sample")
        previous = actual_pts
    return len(expected)


FIELDS = ["frame_id", "pts_us", "source_pts_us"]


def read_csv(path):
    with path.open(newline="", encoding="utf-8") as f:
        reader = csv.DictReader(f)
        if reader.fieldnames != FIELDS:
            raise ValueError(f"CSV header must be {FIELDS}")
        for row in reader:
            if None in row:
                raise ValueError("unexpected CSV field")
            yield Frame(*(int(row[key]) for key in FIELDS))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fps-num", type=int, required=True)
    parser.add_argument("--fps-den", type=int, default=1)
    parser.add_argument("--trim-start-us", type=int, required=True)
    parser.add_argument("--trim-end-us", type=int, required=True)
    parser.add_argument("--source-pts", required=True, type=Path,
                        help="UTF-8 text, one decoded presentation timestamp per line")
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument("--generate", type=Path, help="write expected CSV; no overwrite")
    modes.add_argument("--verify", type=Path, help="verify externally observed decoded CSV")
    parser.add_argument("--offset-us", type=int, default=0)
    parser.add_argument("--tolerance-us", type=int, default=0)
    args = parser.parse_args()
    try:
        source = [int(line) for line in args.source_pts.read_text(encoding="utf-8").splitlines()]
        expected = list(expected_frames(Rate(args.fps_num, args.fps_den), source,
                                        args.trim_start_us, args.trim_end_us))
        if args.generate:
            if args.offset_us or args.tolerance_us:
                raise ValueError("offset/tolerance only apply to verification")
            with args.generate.open("x", newline="", encoding="utf-8") as f:
                writer = csv.DictWriter(f, fieldnames=FIELDS)
                writer.writeheader()
                writer.writerows(vars(frame) for frame in expected)
            print(f"Generated {len(expected)} expected rows; not measured output")
        else:
            count = verify_frames(expected, read_csv(args.verify), args.offset_us, args.tolerance_us)
            print(f"PASS: {count} observed rows match timing oracle")
    except (OSError, ValueError, TypeError) as error:
        parser.exit(1, f"FAIL: {error}\n")


if __name__ == "__main__":
    main()
