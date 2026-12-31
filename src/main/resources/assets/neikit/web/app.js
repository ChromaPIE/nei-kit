"use strict";

const byId = id => document.getElementById(id);
const connection = byId("connection");
const message = byId("message");
const planSection = byId("plan");
const blockedSection = byId("blocked");
let displayed = "";
let copy;

function element(tag, className, text) {
    const node = document.createElement(tag);
    node.className = className;
    if (text !== undefined) node.textContent = text;
    return node;
}

function amount(item) {
    return `${item.approximate ? "≈" : ""}${item.amount}${item.fluid ? " L" : ""}`;
}

function makeStep(step, index) {
    const row = element("li", "step");
    row.dataset.status = step.status;
    const gather = step.status === "GATHER";
    const content = element("div", "content");
    const primary = step.items[0];
    content.append(element("div", "product", primary.name));
    if (!gather) {
        const details = [step.handler + step.circuitSuffix, amount(primary)];
        if (step.batchCrafts > 0) details.push(`${copy.batch} ×${step.batchCrafts}`);
        if (step.processedCrafts > 0 && step.crafts > 0) details.push(`${copy.processed} ×${step.processedCrafts}`);
        const craftable = BigInt(step.craftableCrafts || 0);
        if (craftable > 0n && craftable < BigInt(step.crafts || 0)) details.push(`${copy.craftable} ${craftable}/${step.crafts}`);
        for (const product of step.items.slice(1)) {
            details.push(`${product.name} ${amount(product)}`);
        }
        content.append(element("small", "details", details.filter(Boolean).join(" · ")));
    }
    const right = element("div", "right");
    right.append(element("div", "quantity", gather ? amount(primary) : `×${step.crafts > 0 ? step.crafts : step.processedCrafts}`));
    right.append(element("small", "state", copy[step.status]));
    row.append(element("span", "position", index === undefined ? "" : String(index + 1)), content, right);
    return row;
}

function show(snapshot) {
    const live = snapshot !== null;
    if (live) {
        copy = snapshot.copy;
        document.documentElement.lang = snapshot.language;
        document.documentElement.dir = snapshot.direction;
        document.title = `${copy.title} · NEI Kit`;
        byId("title").textContent = copy.title;
        byId("steps-heading").textContent = copy.steps;
        byId("blocked-heading").textContent = copy.blocked;
    }
    if (!copy) return;
    connection.dataset.live = String(live);
    connection.textContent = live ? copy.live : copy.lost;
    const active = live && snapshot.state === "ACTIVE";
    const steps = active ? snapshot.steps : [];
    const blocked = active ? snapshot.blocked : [];
    message.hidden = active && !snapshot.meStatus;
    message.textContent = active ? snapshot.meStatus || "" : live ? copy[snapshot.state] || "" : copy.offline;
    planSection.hidden = steps.length === 0;
    planSection.dataset.workbenchReady = String(active && snapshot.workbenchReady);
    blockedSection.hidden = blocked.length === 0;
    byId("total").textContent = active ? copy.count : "";
    byId("steps").replaceChildren(...steps.map(makeStep));
    byId("blocked-steps").replaceChildren(...blocked.map(step => makeStep(step)));
}

async function refresh() {
    const controller = new AbortController();
    const timeout = window.setTimeout(() => controller.abort(), 4000);
    try {
        const response = await fetch("/api/plan", { cache: "no-store", signal: controller.signal });
        if (!response.ok) throw new Error(response.status);
        const body = await response.text();
        if (body !== displayed) {
            show(JSON.parse(body));
            displayed = body;
        }
    } catch {
        if (displayed !== null) {
            show(null);
            displayed = null;
        }
    } finally {
        window.clearTimeout(timeout);
        window.setTimeout(refresh, 1000);
    }
}

refresh();
