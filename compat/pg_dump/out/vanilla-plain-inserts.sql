--
-- PostgreSQL database dump
--

\restrict 5XBoQrz5o5T3IOhn47XQ0wiCAwxtbg1nteiTiSxLVToUIHTU717b1NxmSRuu3yW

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

INSERT INTO public.fiction_items VALUES ('F-1', '架空アイテム1', 10);
INSERT INTO public.fiction_items VALUES ('F-2', '架空アイテム2', 20);


--
-- Name: fiction_items fiction_items_pkey; Type: CONSTRAINT; Schema: public; Owner: postgres
--

ALTER TABLE ONLY public.fiction_items
    ADD CONSTRAINT fiction_items_pkey PRIMARY KEY (item_id);


--
-- PostgreSQL database dump complete
--

\unrestrict 5XBoQrz5o5T3IOhn47XQ0wiCAwxtbg1nteiTiSxLVToUIHTU717b1NxmSRuu3yW

