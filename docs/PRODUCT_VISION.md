# Lectra: product vision

*From lectures to knowledge.*

Approved by the owner on 26 November 2026. This file is the reference for
every development session (Claude Code, Codex). Change it only with the
owner's approval.

## Mission

Lectra is a free Android app, specialised in Blackboard, that turns a
student's Blackboard lecture recordings into files they and their AI
assistant can use: a timestamped transcript first, and optionally the audio
and the video, saved on the phone and/or in the student's Google Drive.

Origin: revision needs at PSB Academy (Singapore). Lectures are recorded in Blackboard Collaborate and
often last two to three hours. When a lecture is unclear, the student wants
to give its text to an AI assistant for explanations, summaries, vocabulary
and quizzes. Lectra produces that text; the assistant is the student's own.

## Users

- Students whose institution uses Blackboard (Learn + Collaborate).
- First compatible institution: **PSB Academy** (`psbacademyedu.blackboard.com`,
  Collaborate on `au.bbcollab.com`). Other Blackboard institutions are added
  one by one, and announced as compatible only after real tests.
- Phones less powerful than the owner's (HONOR 600 Pro, Snapdragon 8 Elite,
  12 GB) must remain supported.

## Principles

- Simple: a few clear screens (Home, Courses, Downloads, Settings), modern
  interface, entirely in English.
- Free: no subscription, no advertising.
- Local transcription with Whisper on the phone; no external transcription
  service.
- No permanent backend if it can be avoided.
- Personal data respected: course content stays on the phone and in the
  student's own Google Drive; no analytics; no tokens or cookies leave the app.
- No circumvention of Blackboard restrictions: Lectra only acquires what the
  provider explicitly offers to the student.
- No tool that helps attendance fraud.
- Distribution accessible to students: signed APK on GitHub Releases. Google
  Play is not a priority.

## Excluded features

- Built-in voice recorder.
- General-purpose transcription app outside Blackboard.
- Built-in AI chatbot, AI summaries, automatic translation.
- Complex Whisper settings; manual choice of threads or models.
- Social network features; automatic public sharing of recordings.

Local import stays available as a complement, for course files the student
obtained with permission (including from Android's Share menu).

## Features to preserve

Blackboard sign-in with Microsoft MFA and a persistent session; module and
recording catalog with NEW detection and multi-selection; Blackboard player;
local import; outputs Video MP4, Audio M4A, Transcript TXT; English Whisper
with timestamps; background processing with silent notifications, progress
and ETA; queue, history, cancel and resume; transcript viewer with search;
configurable phone folder; Google Drive with several accounts, configurable
folders, resumable uploads, deletion of the phone copy after a verified
upload, Open folder, Copy link and Share TXT; light and dark themes; signed
APK and GitHub CI. The four main menus stay: Home, Courses, Downloads,
Settings. No new general redesign.

The phases that build on this vision are in [ROADMAP.md](ROADMAP.md); the
current state is in [PROJECT_STATUS.md](PROJECT_STATUS.md).
