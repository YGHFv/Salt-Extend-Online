# Local desktop and automation

- Do not create, enable, or recreate Windows startup entries, scheduled tasks, or persistent runner services for this repository.
- After an authorized push that requires packaging, start the existing registered runner headlessly with `run.cmd --once`. Let it exit automatically after the job completes, and verify that it has stopped.
- Do not automatically open desktop windows for builds, tests, CI, or runner maintenance. Keep routine verification headless or offscreen.
