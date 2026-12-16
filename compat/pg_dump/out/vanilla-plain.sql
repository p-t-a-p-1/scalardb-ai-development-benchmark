--
-- PostgreSQL database dump
--

\restrict HwC2IgCHQzWSx9cTW0k7J0QbjVCCjRB9lV0QZ5LRgU7qnowUOv9iihmESaLdA1o

-- Dumped from database version 17.12 (Debian 17.12-1.pgdg13+1)
-- Dumped by pg_dump version 17.12 (Debian 17.12-1.pgdg13+1)

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET transaction_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SELECT pg_catalog.set_config('search_path', '', false);
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: fiction_items; Type: TABLE; Schema: public; Owner: postgres
--

CREATE TABLE public.fiction_items (
    item_id text NOT NULL,
    name text,
    qty integer
);


ALTER TABLE public.fiction_items OWNER TO postgres;

--
-- Data for Name: fiction_items; Type: TABLE DATA; Schema: public; Owner: postgres
--

COPY public.fiction_items (item_id, name, qty) FROM stdin;
F-1	架空アイテム1	10
F-2	架空アイテム2	20
\.


--
-- Name: fiction_items fiction_items_pkey; Type: CONSTRAINT; Schema: public; Owner: postgres
--

ALTER TABLE ONLY public.fiction_items
    ADD CONSTRAINT fiction_items_pkey PRIMARY KEY (item_id);


--
-- PostgreSQL database dump complete
--

\unrestrict HwC2IgCHQzWSx9cTW0k7J0QbjVCCjRB9lV0QZ5LRgU7qnowUOv9iihmESaLdA1o

