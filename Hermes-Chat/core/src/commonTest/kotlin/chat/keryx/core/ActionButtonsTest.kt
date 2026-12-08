package chat.keryx.core

import chat.keryx.core.model.ActionButtons
import chat.keryx.core.model.ActionButtons.Proposal
import chat.keryx.core.model.ActionButtons.Why
import chat.keryx.core.model.Message
import chat.keryx.core.model.SenderType
import chat.keryx.core.model.ShellRead
import chat.keryx.core.model.ToolCall
import chat.keryx.core.model.ToolStatus
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Action buttons: which turns become a button, which command, under what words — designed
 * against a real turn ("Please put blackpearl to sleep", state.db 2026-12-06), where the agent
 * looked around first (ping, GPU load, ComfyUI status, the cron outputs), ran the one command
 * that did the job, and checked after.
 */
class ActionButtonsTest {

    private fun terminal(command: String, output: String = "ok", exit: Int = 0, extra: String = "") = ToolCall(
        toolId = "t" + command.hashCode(),
        name = "terminal",
        argsJson = buildJsonObject { put("command", JsonPrimitive(command)) }.toString().let {
            if (extra.isEmpty()) it else it.dropLast(1) + "," + extra + "}"
        },
        status = ToolStatus.COMPLETED,
        result = """{"output": ${JsonPrimitive(output)}, "exit_code": $exit, "error": null}""",
    )

    private fun tool(name: String) = ToolCall(toolId = name, name = name, argsJson = "{}", status = ToolStatus.COMPLETED, result = "{}")

    private fun msg(id: String, sender: SenderType, content: String = "", calls: List<ToolCall> = emptyList()) =
        Message(id = id, roomId = "r", sender = sender, content = content, timestamp = 0L, toolCalls = calls)

    private val ping = "ping -c 3 -W 2 100.91.168.121; echo \"---\"; tailscale status | grep -i blackpearl"
    private val gpu = "ssh -i ~/.ssh/blackpearl_cua -o BatchMode=yes -o ConnectTimeout=8 jonat@100.91.168.121 \"nvidia-smi --query-gpu=utilization.gpu,memory.used,memory.total --format=csv,noheader\""
    private val comfy = "ssh -i ~/.ssh/blackpearl_cua -o BatchMode=yes -o ConnectTimeout=8 jonat@100.91.168.121 'powershell -NoProfile -Command \"try { (Invoke-WebRequest -Uri http://127.0.0.1:8188/system_stats -TimeoutSec 3 -UseBasicParsing).StatusCode } catch { (+\\\"no-comfy\\\") }\"'"
    private val outputs = "ls -1 ~/.hermes/cron/output/*/ 2>/dev/null | tail -5"
    private val sleep = "export PATH=\"\$HOME/.local/bin:\$PATH\"; bp-sleep; echo \"exit=\$?\""
    private val after = "sleep 20; ping -c 3 -W 2 100.91.168.121; echo \"---\"; tailscale status 2>/dev/null | grep -i blackpearl"

    private fun blackpearl() = listOf(
        msg("u1", SenderType.ME, "Well done! It worked! Please put blackpearl to sleep now"),
        msg("t1", SenderType.HERMES, calls = listOf(tool("skill_view"))),
        msg("t2", SenderType.HERMES, calls = listOf(terminal(ping), tool("cronjob_manage"))),
        msg("t3", SenderType.HERMES, calls = listOf(terminal(gpu), terminal(comfy), terminal(outputs))),
        msg("t4", SenderType.HERMES, calls = listOf(terminal(sleep, "blackpearl asleep (ping dead)\nexit=0"))),
        msg("t5", SenderType.HERMES, calls = listOf(terminal(after, "100% packet loss", exit = 1))),
        msg("a1", SenderType.HERMES, "Done — blackpearl is asleep."),
        msg("u2", SenderType.ME, "thanks"),
    )

    @Test fun theRealTurnOffersTheOneCommandThatDidTheJob() {
        val turn = assertNotNull(ActionButtons.turnOf(blackpearl(), "a1"))
        val offer = assertIs<Proposal.Offer>(ActionButtons.propose(turn))
        assertEquals("Put blackpearl to sleep", offer.label)
        // The failed check after is not offered; the looking-around is offered unticked.
        assertEquals(listOf(ping, gpu, comfy, outputs, sleep), offer.steps.map { it.command })
        assertEquals(setOf(4), offer.picked)
        assertTrue(offer.steps[4].action)
        assertFalse(offer.steps[4].destructive)
    }

    @Test fun theRequestItselfFindsTheSameTurn() {
        val fromRequest = ActionButtons.turnOf(blackpearl(), "u1")
        val fromReply = ActionButtons.turnOf(blackpearl(), "a1")
        assertEquals(fromReply, fromRequest)
        // The next request is its own (empty) turn.
        assertEquals(0, ActionButtons.turnOf(blackpearl(), "u2")?.calls?.size)
        assertNull(ActionButtons.turnOf(listOf(msg("a", SenderType.HERMES, "hi")), "a"))
    }

    @Test fun aTurnThatRanNothingOrOnlyThoughtIsNotAButton() {
        val chat = listOf(msg("u", SenderType.ME, "what's a good name for a cat?"), msg("a", SenderType.HERMES, "Miso."))
        assertEquals(Proposal.NotPossible(Why.NO_COMMAND), ActionButtons.propose(ActionButtons.turnOf(chat, "a")!!))
        val search = listOf(
            msg("u", SenderType.ME, "find me the latest ROCm release"),
            msg("t", SenderType.HERMES, calls = listOf(tool("web_search"), tool("web_extract"))),
            msg("a", SenderType.HERMES, "ROCm 7.2."),
        )
        assertEquals(Proposal.NotPossible(Why.THINKING), ActionButtons.propose(ActionButtons.turnOf(search, "u")!!))
        // A command that failed is not the job either.
        val failed = ActionButtons.Turn("restart it", listOf(terminal("systemctl restart foo", "denied", exit = 1)))
        assertEquals(Proposal.NotPossible(Why.NO_COMMAND), ActionButtons.propose(failed))
    }

    @Test fun manyDifferentChangesAreNotOneButton() {
        val calls = (1..7).map { terminal("make step$it") }
        assertEquals(Proposal.NotPossible(Why.TOO_MANY), ActionButtons.propose(ActionButtons.Turn("build it", calls)))
    }

    @Test fun aShortSequenceIsTickedInOrder() {
        val calls = listOf(terminal("cd ~/app && git pull"), terminal("git status"), terminal("systemctl --user restart app"))
        val offer = assertIs<Proposal.Offer>(ActionButtons.propose(ActionButtons.Turn("Could you update the app please?", calls)))
        assertEquals(setOf(0, 2), offer.picked)
        assertEquals("Update the app", offer.label)
    }

    @Test fun aStatusTurnOffersItsCheck() {
        val offer = assertIs<Proposal.Offer>(
            ActionButtons.propose(ActionButtons.Turn("how full is the disk?", listOf(terminal("df -h /")))),
        )
        assertEquals(setOf(0), offer.picked)
        assertFalse(offer.steps[0].action)
        assertEquals("How full is the disk", offer.label)
    }

    @Test fun backgroundAndRepeatedCallsAreLeftOut() {
        val calls = listOf(
            terminal("python3 -m http.server", extra = "\"background\": true"),
            terminal("bp-wake"), terminal("bp-wake"),
        )
        val offer = assertIs<Proposal.Offer>(ActionButtons.propose(ActionButtons.Turn("wake blackpearl", calls)))
        assertEquals(listOf("bp-wake"), offer.steps.map { it.command })
    }

    @Test fun lookingVersusDoing() {
        listOf(
            ping, gpu, comfy, outputs, after, "df -h", "systemctl status nginx", "docker ps -a",
            "git log --oneline -5", "curl -s http://localhost:8188/system_stats", "journalctl -u x -n 50",
            "cat /etc/hostname | head -1", "sed -n 1,20p file", "nvidia-smi", "sudo zpool status",
            "bash -lc 'uptime'", "if ping -c1 host; then echo up; fi",
        ).forEach { assertTrue(ShellRead.looksOnly(it), "should only look: $it") }
        listOf(
            sleep, "systemctl --user restart comfyui", "docker compose up -d", "curl -X POST http://x/api",
            "curl -d '{}' http://x", "sed -i 's/a/b/' f", "echo hi > /etc/motd", "git pull",
            "ssh host 'powershell -Command \"Stop-Computer -Force\"'", "nvidia-smi -pl 200", "~/.local/bin/bp-sleep 2>&1 | tail -20",
            "ssh bp 'rundll32.exe powrprof.dll,SetSuspendState 0,1,0'",
        ).forEach { assertFalse(ShellRead.looksOnly(it), "should count as doing: $it") }
    }

    @Test fun destructiveCommandsAskEveryTime() {
        listOf(
            "rm -rf ~/tmp/build", "sudo shutdown -h now", "reboot", "pkill -f comfy", "kill 1234",
            "git push origin main", "git reset --hard HEAD~1", "docker system prune -af", "mkfs.ext4 /dev/sdb1",
            "dd if=img of=/dev/sdb", "psql -c 'DROP TABLE users'", "ssh nas 'sudo poweroff'",
            "ssh bp 'powershell -Command \"Remove-Item C:\\\\tmp -Recurse\"'", "systemctl stop nginx", "format C:",
            "ssh bp 'shutdown /h'",
        ).forEach { assertTrue(ActionButtons.destructive(it), "should ask: $it") }
        listOf(
            sleep, gpu, "systemctl --user restart comfyui", "git pull", "echo rm", "grep -r kill .",
            "docker compose up -d", "nvidia-smi --query-gpu=name --format=csv",
        ).forEach { assertFalse(ActionButtons.destructive(it), "should not ask: $it") }
    }

    @Test fun labelsReadLikeAButton() {
        assertEquals("Put blackpearl to sleep", ActionButtons.suggestLabel("Please put blackpearl to sleep quickly", "bp-sleep"))
        assertEquals("Restart comfy", ActionButtons.suggestLabel("hey sy, can you restart comfy for me? thanks", "x"))
        assertEquals("Bp-sleep", ActionButtons.suggestLabel("please", "~/.local/bin/bp-sleep --now"))
        val long = ActionButtons.suggestLabel("pull the latest images for every container on the media server and restart them", "x")
        assertTrue(long.length <= ActionButtons.MAX_LABEL)
        assertFalse(long.endsWith(" "))
    }

    @Test fun scriptRoundTripsTheCommandVerbatim() {
        val step = ActionButtons.Step(comfy, action = true, destructive = false)
        val body = ActionButtons.scriptBody("Check comfy's status", listOf(step))
        assertTrue(body.startsWith("#!/usr/bin/env bash\n"))
        assertEquals(comfy, ActionButtons.commandOf(body))
        val seq = ActionButtons.scriptBody(
            "Update",
            listOf(
                ActionButtons.Step("git pull", workdir = "/srv/it's here", action = true, destructive = false),
                ActionButtons.Step("make install", action = true, destructive = false),
            ),
        )
        assertEquals("(cd '/srv/it'\\''s here' && git pull)\nmake install", ActionButtons.commandOf(seq))
        assertTrue("set -e\n" in seq)
        assertNull(ActionButtons.commandOf("#!/bin/sh\necho hi\n"))
    }

    @Test fun scriptNamesAreSafeAndRecognised() {
        val name = ActionButtons.scriptName("Put blackpearl to sleep!", "K3x9")
        assertEquals("keryx-button-put-blackpearl-to-sleep-k3x9.sh", name)
        assertEquals("keryx-button-button.sh", ActionButtons.scriptName("…", ""))
        assertTrue(ActionButtons.isButtonJob("Anything", name, noAgent = true))
        assertTrue(ActionButtons.isButtonJob("Button: Sleep", "other.sh", noAgent = true))
        assertFalse(ActionButtons.isButtonJob("Button: Sleep", name, noAgent = false))
        assertFalse(ActionButtons.isButtonJob("Argus — ecosystem sweep", "argus-daily.sh", noAgent = true))
    }

    @Test fun theCreateCallIsAStockScriptJobThatNeverFiresItself() {
        val o = Json.parseToJsonElement(ActionButtons.createBody("Put blackpearl to sleep", "keryx-button-x.sh")).jsonObject
        assertEquals("Button: Put blackpearl to sleep", (o["name"] as JsonPrimitive).content)
        assertEquals("every 36500d", (o["schedule"] as JsonPrimitive).content)
        assertEquals("keryx-button-x.sh", (o["script"] as JsonPrimitive).content)
        assertEquals("true", (o["no_agent"] as JsonPrimitive).content)
        assertEquals("local", (o["deliver"] as JsonPrimitive).content)
        val r = Json.parseToJsonElement(ActionButtons.renameBody("Sleep now")).jsonObject
        assertEquals("""{"name":"Button: Sleep now"}""", r["updates"].toString())
    }

    // The dashboard's own list shape (GET /api/cron/jobs, trimmed from a live answer).
    private val listBody = """[
      {"id":"d633abd2a891","name":"Argus — ecosystem sweep","script":"argus-daily.sh","no_agent":true,
       "profile":"default","hermes_home":"/home/u/.hermes","last_run_at":"2026-12-08T08:00:34-06:00","last_status":"ok","live_execution":null},
      {"id":"aa11bb22cc33","name":"Button: Put blackpearl to sleep","script":"keryx-button-put-blackpearl-to-sleep-k3x9.sh",
       "no_agent":true,"profile":"default","hermes_home":"/home/u/.hermes","last_run_at":null,"last_status":null,
       "last_error":null,"live_execution":null},
      {"id":"bb22cc33dd44","name":"Button: Morning brief","prompt":"brief me","no_agent":false,"profile":"default"}
    ]"""

    @Test fun onlyButtonJobsAreReadBack() {
        val jobs = assertNotNull(ActionButtons.jobs(listBody))
        val b = jobs.single()
        assertEquals("aa11bb22cc33", b.id)
        assertEquals("Put blackpearl to sleep", b.label)
        assertEquals("/home/u/.hermes/scripts/keryx-button-put-blackpearl-to-sleep-k3x9.sh", b.scriptPath)
        assertEquals("default", b.profile)
        assertNull(ActionButtons.jobs("<!doctype html>"))
    }

    @Test fun aRunSettlesAndSaysWhatHappened() {
        val before = ActionButtons.jobs(listBody)!!.single()
        val running = before.copy(live = true)
        assertFalse(ActionButtons.settled(before.lastRunAt, running))
        val done = before.copy(lastRunAt = "2026-12-08T09:00:00-06:00", lastStatus = "ok")
        assertTrue(ActionButtons.settled(before.lastRunAt, done))
        val preview = "# Cron Job: Button: Put blackpearl to sleep **Job ID:** aa11 **Run Time:** 2026-12-08 09:00:00 **Mode:** no_agent (script) --- blackpearl asleep (ping dead)"
        assertEquals(ActionButtons.Outcome(true, "blackpearl asleep (ping dead)"), ActionButtons.outcome(done, preview))
        assertEquals(ActionButtons.Outcome(true, ""), ActionButtons.outcome(done, "… **Mode:** no_agent (script) --- [SILENT]"))
        val failed = done.copy(lastStatus = "error", lastError = "Script exited with code 255:\nssh: connect to host timed out")
        assertEquals(ActionButtons.Outcome(false, "Script exited with code 255:"), ActionButtons.outcome(failed, preview))
    }
}
