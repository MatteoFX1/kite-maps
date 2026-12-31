# Helping with Kite

Thanks for wanting to help! Kite is a small hobby project, so the easiest ways in are:

- **Found a bug?** [Open a bug report](https://github.com/matteofx1/kite-maps/issues/new/choose).
  The form asks for your phone and Kite version, which saves a lot of questions.
- **Have an idea?** Use the idea form on the same page. Pictures from other apps help.
- **A question or help installing?** There's a question form on the same page, and the
  [common questions](README.md#-questions) may already answer it.
- **Security problem?** Please report it privately, see [SECURITY.md](SECURITY.md).

## Pull requests

Pull requests are welcome. A few things that help them land:

- Keep one change per pull request, and say what it fixes or adds in plain words.
- Kite is one app for both phones (see "How it's built" in the [README](README.md)). A change should
  work on iPhone **and** Android.
- Run the engine tests before you send it: `cd android && ./gradlew -PcoreOnly :core:jvmTest`.
- Add a line to [CHANGELOG.md](CHANGELOG.md) under the next version.
- Kite is GPL-3.0. By sending a pull request you agree your change is shared under the same licence.

Every pull request is built for both phones automatically, so you don't need a Mac.

## Be kind

Please follow the [code of conduct](CODE_OF_CONDUCT.md).
