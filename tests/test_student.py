#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Unit & integration tests for NEW-ANTY Student/Teacher/Consolidation pipeline."""

import os
import sys
import tempfile
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT not in sys.path:
    sys.path.insert(0, ROOT)

from src.data_scenarios import NEW_INTENT_SCENARIOS
from src.student import AbstainConfig, SelfGrowingStudent, read_tsv
from src.teacher import MockTeacher

BASE_MODEL = os.path.join(ROOT, "base_model", "model.bin")
BASE_TEST = os.path.join(ROOT, "data", "base_test.tsv")


class TestNewAnty(unittest.TestCase):
    def test_load_v1_parity(self):
        student = SelfGrowingStudent(BASE_MODEL)
        self.assertEqual(student.classes, 6)
        self.assertEqual(student.buckets, 65536)
        self.assertEqual(student.model_bytes_v1(), 393283)
        ev = student.evaluate(read_tsv(BASE_TEST))
        self.assertGreater(ev["accuracy"], 0.99)

    def test_dynamic_class_expansion_and_size_growth(self):
        student = SelfGrowingStudent(BASE_MODEL)
        before = student.model_bytes_v1()
        added = student.add_class("WEATHER", "날씨 확인")
        self.assertTrue(added)
        self.assertEqual(student.classes, 7)
        # Adding 1 class increases weights by exactly 65,536 bytes + label length + newline
        self.assertEqual(student.model_bytes_v1() - before, 65536 + len("WEATHER") + 1)

    def test_distillation_consolidation_and_ikm2_roundtrip(self):
        student = SelfGrowingStudent(BASE_MODEL, abstain_config=AbstainConfig())
        teacher = MockTeacher(NEW_INTENT_SCENARIOS)

        utterance = "오늘 서울 날씨 어때"
        t_resp = teacher.consult(utterance, student.descriptions)
        self.assertEqual(t_resp.action, "new")
        self.assertEqual(t_resp.label, "WEATHER")

        student.absorb_teacher_knowledge(
            label=t_resp.label,
            seed_text=utterance,
            synthetic_examples=t_resp.synthetic_examples,
            description=t_resp.description,
            is_new_class=True,
        )
        base_rows = read_tsv(BASE_TEST)
        report = student.consolidate(eval_rows=base_rows, min_acc=0.95)
        self.assertTrue(report.accepted)
        self.assertGreater(report.eval_acc_after, 0.98)

        # Generalizes to unseen test paraphrase
        unseen = student.predict("이번 주 날씨 좀 봐줘")
        self.assertEqual(unseen.label, "WEATHER")

        # Save and reload IKM2
        with tempfile.TemporaryDirectory() as tmp:
            p = os.path.join(tmp, "grown.ikm2")
            student.save(p, format_v2=True, backup=False)
            reloaded = SelfGrowingStudent(p)
            self.assertEqual(reloaded.classes, 7)
            self.assertEqual(reloaded.predict("이번 주 날씨 좀 봐줘").label, "WEATHER")
            self.assertEqual(reloaded.predict("엄마한테 전화해줘").label, "CALL")


if __name__ == "__main__":
    unittest.main(verbosity=2)
