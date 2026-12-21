import json
import uuid

import httpx

from app.agent.checkpoint import create_checkpointer
from app.agent.graph import SupportAgent
from app.agent.tools import ToolsApiClient, acting_as
from tests.test_agent import ME, FakeTools, _token_for, chat, tools  # noqa: F401  (fixture)

STAFF = str(uuid.uuid4())


def staff_headers(role="AGENT"):
    return {"Authorization": f"Bearer {_token_for(STAFF, role)}"}


def _ask_for_big_refund(client, conversation="c-big"):
    body = chat(client, "I want a full refund for ORD-1001", conversationId=conversation, messageId="m-1")
    assert body["pendingApproval"] is not None
    return body["pendingApproval"]["approvalId"]


def test_human_approves_and_the_paused_graph_finishes_the_refund(client, tools):
    approval_id = _ask_for_big_refund(client)
    pending = client.get("/api/ai/agent/approvals", headers=staff_headers()).json()
    assert [p["id"] for p in pending] == [approval_id] and pending[0]["amount"] == "3499.00"

    waiting = chat(client, "any update?", conversationId="c-big", messageId="m-2")
    assert waiting["escalationReason"] == "AWAITING_APPROVAL" and tools.refunds == {}

    r = client.post(f"/api/ai/agent/approvals/{approval_id}", headers=staff_headers(), json={"approved": True})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["approval"]["status"] == "EXECUTED" and body["approval"]["refundId"]
    assert body["customerReply"].startswith("Done. I've refunded ₹3,499.00")
    assert len(tools.refunds) == 1
    assert client.get("/api/ai/agent/approvals", headers=staff_headers()).json() == []

    # the node that created the approval ran twice (pause, then resume); it still made one row
    with client.app.state.pool.connection() as conn:
        assert conn.execute("SELECT count(*) FROM agent_approvals").fetchone()[0] == 1

    again = client.post(f"/api/ai/agent/approvals/{approval_id}", headers=staff_headers(), json={"approved": True})
    assert again.status_code == 409 and again.json()["code"] == "ALREADY_DECIDED"


def test_rejection_tells_the_customer_with_the_note(client, tools):
    approval_id = _ask_for_big_refund(client, "c-reject")
    body = client.post(f"/api/ai/agent/approvals/{approval_id}", headers=staff_headers(),
                       json={"approved": False, "note": "The return window has closed"}).json()
    assert body["approval"]["status"] == "REJECTED" and tools.refunds == {}
    assert "couldn't approve" in body["customerReply"] and "return window" in body["customerReply"]
    # the conversation is free again
    assert chat(client, "Where is ORD-1002?", conversationId="c-reject")["escalationReason"] is None


def test_customers_cannot_see_or_decide_approvals(client, tools):
    approval_id = _ask_for_big_refund(client, "c-guard")
    customer = {"Authorization": f"Bearer {_token_for(ME, 'CUSTOMER')}"}
    assert client.get("/api/ai/agent/approvals", headers=customer).status_code == 403
    assert client.post(f"/api/ai/agent/approvals/{approval_id}", headers=customer,
                       json={"approved": True}).status_code == 403
    assert client.post(f"/api/ai/agent/approvals/{uuid.uuid4()}", headers=staff_headers(),
                       json={"approved": True}).status_code == 404


def test_follow_up_message_reuses_the_order_from_saved_state(client, tools):
    chat(client, "Where is ORD-1001?", conversationId="c-follow")
    # a fresh agent with a fresh Redis connection: the state must come from Redis, not memory
    s = client.app.state
    agent = SupportAgent(s.agent._classifier, tools, s.answers, s.settings, create_checkpointer(s.settings), s.approvals)
    result = agent.run("Please refund ₹300 for it", ME, conversation_id=f"{ME}:c-follow", message_id="m-9")
    assert result["actions"][-1]["tool"] == "create_refund" and result["actions"][-1]["orderNumber"] == "ORD-1001"


def test_conversations_are_private_to_each_customer(client, tools):
    chat(client, "Where is ORD-1001?", conversationId="shared-id")
    other = chat(client, "Refund ₹300 for it", user=str(uuid.uuid4()), conversationId="shared-id")
    assert "order number" in other["reply"] and other["actions"] == []


def test_stream_sends_steps_then_the_reply(client, tools):
    headers = {"Authorization": f"Bearer {_token_for(ME, 'CUSTOMER')}"}
    with client.stream("POST", "/api/ai/agent/stream", headers=headers,
                       json={"message": "Where is ORD-1002?", "conversationId": "c-sse"}) as r:
        assert r.status_code == 200 and r.headers["content-type"].startswith("text/event-stream")
        text = "".join(r.iter_text())
    events = [block.split("\n") for block in text.strip().split("\n\n")]
    names = [e[0].removeprefix("event: ") for e in events]
    assert names == ["step", "step", "step", "reply", "done"]
    assert [json.loads(e[1][6:])["node"] for e in events[:3]] == ["classify", "lookup_order", "reply_status"]
    reply = json.loads(events[3][1][6:])
    assert reply["conversationId"] == "c-sse" and "shipped" in reply["reply"]


def test_approved_refund_runs_with_the_approvers_token(settings):
    seen = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request.headers["Authorization"])
        return httpx.Response(201, json={"id": "r-1", "orderNumber": "ORD-1001", "amount": 3499.0})

    tools_client = ToolsApiClient(settings, transport=httpx.MockTransport(handler))
    with acting_as("approver-token"):
        tools_client.create_refund("ORD-1001", 1, "x", "k1")
    tools_client.create_refund("ORD-1001", 1, "x", "k2")
    assert seen[0] == "Bearer approver-token" and seen[1] != "Bearer approver-token"
