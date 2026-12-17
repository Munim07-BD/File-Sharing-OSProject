# Project Objectives: Process Scheduling & Context Switching Simulator

**Course:** CSE 323 – Operating System Design
**Assessment:** Term Project and Presentation (20%), assessed by Demonstration and Report

---

## 1. Project Summary

This project builds a small user-level OS kernel simulator. It creates and manages processes, moves them between process states, performs **context switching** on timer interrupts, and schedules them with several **CPU scheduling algorithms**. It also collects performance data so the algorithms can be compared.

---

## 2. Course Topics This Project Covers

These topics come from the course summary in the CSE 323 course form:

| Course Topic | How the Project Covers It |
|---|---|
| Process state transition | Each process moves through the states New → Ready → Running → Waiting → Terminated |
| Interrupts | A periodic timer interrupt (`SIGALRM` / `setitimer`) triggers preemption; simulated I/O completion interrupts wake waiting processes |
| Context switching | The CPU context (registers, stack, program counter) of each task is saved and restored, using `ucontext` (`getcontext` / `swapcontext`) or `setjmp` / `longjmp` |
| Processor scheduling | FCFS, SJF, SRTF, Priority (preemptive and non-preemptive), Round Robin, and Multilevel Feedback Queue |
| Asynchronism & mutual exclusion | Shared kernel data such as the ready queue is protected with locks or semaphores, and race conditions are shown |
| Deadlocks *(optional extension)* | Banker's algorithm for resource requests, or a resource-allocation-graph detector |
| Multi-processing *(optional extension)* | Multiple simulated CPUs, each with its own run queue, plus load balancing |
| Computer systems performance | Waiting time, turnaround time, response time, throughput, CPU utilization, and context-switch overhead are measured |

---

## 3. Project Objectives (Mapped to Course Objectives)

| # | Project Objective | Course Objective It Reflects |
|---|---|---|
| PO-1 | Design the core structures of a minimal OS kernel: the **Process Control Block (PCB)**, process table, ready/wait queues, and a dispatcher | *Learn the basic construction and requirements of an OS* |
| PO-2 | Implement process **creation, state transitions, and termination**, and handle each state change correctly | *Learn how an OS creates, manages, modifies, schedules and resolves conflicts during process management* |
| PO-3 | Implement **context switching** that saves and restores CPU context between processes, triggered by timer interrupts | *Learn how an OS creates, manages, modifies, schedules…* |
| PO-4 | Implement and compare several **CPU scheduling algorithms** (FCFS, SJF, SRTF, Priority, RR, MLFQ) | *Learn how an OS… schedules… during process management* |
| PO-5 | Resolve **conflicts** between concurrent processes with mutual exclusion (mutex/semaphore) and, optionally, deadlock avoidance or detection | *…resolves conflicts during process management* |
| PO-6 | Use real **system-level calls** (`fork`, `exec`, `wait`, `kill`, signals, pipes, `setitimer`) for process control and **inter-process communication** | *Run system-level communication schemes among processes through programming them* |
| PO-7 | Track each process's **memory footprint** (stack per task, PCB allocation) *(optional extension)* | *Learn about memory management schemes for user- and system-level processes* |
| PO-8 | Compare the project's scheduler with a **real OS scheduler** (Linux CFS, or Android's scheduling and process lifecycle) | *Compare a recent OS (e.g., Android) with the baseline OS presented in the course* |

---

## 4. Mapping to Course Outcomes (COs)

| Course Outcome | How the Project Meets It |
|---|---|
| **CO1:** Solve problems and judge which OS constructs (e.g., process management) suit a resource-constrained system *(Evaluate)* | Benchmark the scheduling algorithms on the same workloads and **justify which one fits** a resource-constrained setting (e.g., embedded or real-time systems against interactive ones) |
| **CO2:** Design a system that communicates with hardware components using the OS's system-level API *(Create, assessed through Project → Demonstration and Report)* | Build the scheduler on **real OS APIs**: hardware timer interrupts through `setitimer`/`SIGALRM`, context save/restore through `ucontext`, and process control and IPC through POSIX system calls. **Collect and analyze data points** (timings, switch counts, CPU utilization) |
| **CO3:** Analyze OS design in a current platform (e.g., Android) against the theory *(Analyze)* | In the report, compare the project's scheduler and process states with the **Linux CFS / Android** process lifecycle and scheduling policy |

> **Note:** The course form assesses **CO2** through the term project, so the project should use **real system calls and hardware timers**, not only a pure on-paper simulation. The scheduling theory supports CO1, and the comparison section of the report supports CO3.

---

## 5. Expected Deliverables

1. **Working simulator** (C on Linux/WSL is recommended, for direct access to POSIX APIs)
   - Selectable scheduling algorithm and time quantum
   - Real context switching between user-level tasks
2. **Visual output:** a Gantt chart of CPU execution and a timeline of process states
3. **Performance report:** a table and graphs of average waiting, turnaround, and response time, throughput, CPU utilization, and context-switch count for each algorithm
4. **Comparison section:** the project's scheduler compared with Linux CFS / Android
5. **Live demonstration and presentation**

---

## 6. Performance Metrics to Collect

| Metric | Formula / Meaning |
|---|---|
| Turnaround Time | Completion time − Arrival time |
| Waiting Time | Turnaround time − Burst time |
| Response Time | First run time − Arrival time |
| Throughput | Processes completed ÷ Total time |
| CPU Utilization | Busy time ÷ Total time × 100% |
| Context-Switch Overhead | Number of switches × Average switch cost (measured) |
